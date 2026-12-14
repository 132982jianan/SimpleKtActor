package game.room.modules.ball.manager

import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.modules.ball.config.BallConfigModule
import game.common.modules.chat.config.ChatConfigModule
import game.common.modules.id.IdService
import game.common.modules.item.config.ItemConfigModule
import game.common.modules.mail.config.MailConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.BallEjectResp
import game.proto.BallLeaveRoomResp
import game.proto.BallPlayerDeadPush
import game.proto.BallSplitResp
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatMessage
import game.proto.ChatMessagePush
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.MailRewardItem
import game.room.modules.ball.actor.BallRoomActor
import game.room.modules.ball.actor.BallRoomActorId
import game.room.modules.ball.actor.BallRoomActorState
import game.room.modules.ball.model.BallAoiGrid
import game.room.modules.ball.model.BallPlayerEntity
import game.rpc.proto.BallRoomChatHistoryAnswer
import game.rpc.proto.BallRoomChatHistoryAsk
import game.rpc.proto.BallRoomChatSendAnswer
import game.rpc.proto.BallRoomChatSendAsk
import game.rpc.proto.BallRoomCreateAnswer
import game.rpc.proto.BallRoomCreateAsk
import game.rpc.proto.BallRoomDisconnectAnswer
import game.rpc.proto.BallRoomDisconnectAsk
import game.rpc.proto.BallRoomEjectAnswer
import game.rpc.proto.BallRoomEjectAsk
import game.rpc.proto.BallRoomLeaveAnswer
import game.rpc.proto.BallRoomLeaveAsk
import game.rpc.proto.BallRoomMoveDirAnswer
import game.rpc.proto.BallRoomMoveDirAsk
import game.rpc.proto.BallRoomReconnectAnswer
import game.rpc.proto.BallRoomReconnectAsk
import game.rpc.proto.BallRoomShutdownAsk
import game.rpc.proto.BallRoomSplitAnswer
import game.rpc.proto.BallRoomSplitAsk
import game.rpc.proto.BallRoomTickAsk
import game.rpc.proto.CenterBallPlayerLeftRoomAsk
import game.rpc.proto.CenterBallRoomFinishedAsk
import game.rpc.proto.CenterMailSendPlayerAsk
import game.rpc.proto.GameBallSettleAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.math.hypot
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 功能：球球大作战房间生命周期管理器，负责开房补 AI、20Hz 防积压 Tick 调度、3s 复活、重连快照、主动退房、局终双通道结算与停服退费。
 */
object BallRoomLifecycleManager : IService {
    private const val TICK_INTERVAL_MS = 50L
    private const val DT_SEC = 0.05f

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val aoiGridManager: BallAoiGridManager
        get() = SingletonFactory.getInst(BallAoiGridManager::class.java)

    private val physicsManager: BallPhysicsManager
        get() = SingletonFactory.getInst(BallPhysicsManager::class.java)

    private val botAiManager: BallBotAiManager
        get() = SingletonFactory.getInst(BallBotAiManager::class.java)

    private val syncManager: BallSyncManager
        get() = SingletonFactory.getInst(BallSyncManager::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：创建纯内存球球房间，生成真人（首命应用质量加成）与自动补位 AI、初始化食物与绿刺并启动 20Hz Tick。
     */
    fun handleCreateRoom(
        actor: BallRoomActor,
        ask: BallRoomCreateAsk,
        startTickLoop: Boolean = true,
        random: Random = Random.Default,
    ): BallRoomCreateAnswer {
        val tierConfig = BallConfigModule.getEnabledTier(ask.tierId)
            ?: return BallRoomCreateAnswer.newBuilder().setOk(false).setMessage("球球场次不存在或未开放").build()
        val nowMs = System.currentTimeMillis()
        val endMs = nowMs + tierConfig.roundDurationSec * 1000L
        val state = BallRoomActorState(
            roomId = ask.roomId,
            tierId = tierConfig.tierId,
            tierName = tierConfig.tierName,
            mapSize = tierConfig.mapSize,
            roundDurationSec = tierConfig.roundDurationSec,
            targetFoodCount = tierConfig.foodCount,
            targetVirusCount = tierConfig.virusCount,
            startPhysicalMs = nowMs,
            endPhysicalMs = endMs,
            aoiGrid = BallAoiGrid(tierConfig.mapSize),
        )
        actor.state = state
        actor.onClose {
            state.tickJob?.cancel()
            state.tickJob = null
        }

        // 1. 生成常驻食物与绿刺
        physicsManager.replenishFoods(state, random)
        physicsManager.replenishViruses(state, nowMs, forceAll = true, random = random)

        // 2. 生成全部参战真人玩家（首命应用开局质量加成券）
        val baseMass = BallConfigModule.baseMass.toFloat()
        for ((idx, participant) in ask.participantsList.withIndex()) {
            val brief = participant.brief
            val playerEntity = BallPlayerEntity(
                playerId = brief.playerId,
                nickname = brief.nickname,
                colorIndex = (idx + random.nextInt(16)) % 16,
                isBot = false,
                aiPersonality = 2,
                online = true,
                aiTakeover = false,
                gameNodeId = NodeId(participant.gameNodeId),
                entryBeans = participant.entryBeans,
                boostMass = participant.boostMass.coerceAtLeast(0),
            )
            state.playerId2EntityMap[playerEntity.playerId] = playerEntity
            val spawnMass = baseMass + playerEntity.boostMass.toFloat()
            physicsManager.spawnPlayerAtSafeLocation(state, playerEntity, spawnMass, nowMs, random)
        }

        // 3. 房内纯内存 AI 自动补位至 targetPlayerCount
        val botCount = (tierConfig.targetPlayerCount - ask.participantsCount).coerceAtLeast(0)
        for (botIdx in 0 until botCount) {
            val botId = -(botIdx + 1L)
            val botEntity = BallPlayerEntity(
                playerId = botId,
                nickname = botAiManager.botNameForIndex(botIdx),
                colorIndex = (botIdx * 3 + 5) % 16,
                isBot = true,
                aiPersonality = botIdx % 3,
                online = false,
                aiTakeover = false,
                gameNodeId = null,
            )
            state.playerId2EntityMap[botId] = botEntity
            val botSpawnMass = baseMass + random.nextInt(0, 12).toFloat()
            physicsManager.spawnPlayerAtSafeLocation(state, botEntity, botSpawnMass, nowMs, random)
        }

        // 4. 向全部在线真人推送首帧全量 AOI 快照
        if (startTickLoop) {
            for (playerEntity in state.playerId2EntityMap.values) {
                if (!playerEntity.isBot && playerEntity.online) {
                    syncManager.pushFullSnapshot(state, playerEntity, nowMs)
                }
            }
            scheduleNextTick(actor, state)
        }

        logger.info {
            "球球房间创建完成: roomId=${state.roomId}, tierId=${state.tierId}, humans=${ask.participantsCount}, bots=$botCount, mapSize=${state.mapSize}"
        }
        return BallRoomCreateAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：处理 20Hz 防积压物理拍（物理推进、4分片 AI、碰撞与复活、10Hz AOI 同步、1Hz 榜单同步与局终结算）。
     */
    suspend fun handleTick(actor: BallRoomActor, ask: BallRoomTickAsk) {
        if (!actor.hasState()) {
            return
        }
        val state = actor.state
        if (state.finished || ask.tickSeq != state.tickSeq) {
            return
        }
        val nowMs = System.currentTimeMillis()
        if (nowMs >= state.endPhysicalMs) {
            finishRoundAndSettle(actor, state, nowMs)
            return
        }

        state.tickSeq++
        // 1. 4 分片错峰 AI 决策（含断线托管真人）
        botAiManager.stepAiShard(state, nowMs)

        // 2. 权威物理与网格碰撞判定
        physicsManager.stepPhysicsTick(
            state = state,
            dtSec = DT_SEC,
            nowMs = nowMs,
            onPlayerWiped = { victim, killerName ->
                if (!victim.isBot && victim.online) {
                    syncManager.postToPlayer(
                        victim,
                        BallPlayerDeadPush.newBuilder()
                            .setRoomId(state.roomId)
                            .setKillerName(killerName)
                            .setRespawnDelayMs(BallConfigModule.respawnSec * 1000)
                            .setDeathCount(victim.deathCount)
                            .build(),
                    )
                }
            },
        )

        // 3. 补充食物与绿刺、处理 3 秒安全复活队列
        physicsManager.replenishFoods(state)
        physicsManager.replenishViruses(state, nowMs)
        processRespawns(state, nowMs)

        // 4. 每 2 拍（10Hz）向在线真人推送 AOI 视野差量
        if ((state.tickSeq and 1L) == 0L) {
            syncManager.pushAoiDeltaToOnlineHumans(state, nowMs)
        }

        // 5. 每 1000ms（1Hz）推送 Top 10 质量排行榜与小地图点位
        if (nowMs - state.lastRankSyncMs >= 1000L) {
            state.lastRankSyncMs = nowMs
            syncManager.pushRankSyncToOnlineHumans(state, nowMs)
        }

        scheduleNextTick(actor, state)
    }

    /*
     功能：处理玩家高频转向输入 BallRoomMoveDirAsk。
     */
    fun handleMoveDir(actor: BallRoomActor, ask: BallRoomMoveDirAsk): BallRoomMoveDirAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return BallRoomMoveDirAnswer.newBuilder().setCode(ErrorCode.BallRoomNotFound).build()
        }
        val playerEntity = actor.state.playerId2EntityMap[ask.playerId]
            ?: return BallRoomMoveDirAnswer.newBuilder().setCode(ErrorCode.BallRoomNotFound).build()
        val len = hypot(ask.dirX, ask.dirY)
        if (len > 0.001f) {
            playerEntity.dirX = ask.dirX / len
            playerEntity.dirY = ask.dirY / len
        }
        playerEntity.speedRatio = ask.speedRatio.coerceIn(0f, 1f)
        return BallRoomMoveDirAnswer.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理玩家 Space 分身弹射请求。
     */
    fun handleSplit(actor: BallRoomActor, ask: BallRoomSplitAsk): BallRoomSplitAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return BallRoomSplitAnswer.newBuilder()
                .setResponse(BallSplitResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
                .build()
        }
        val playerEntity = actor.state.playerId2EntityMap[ask.playerId]
            ?: return BallRoomSplitAnswer.newBuilder()
                .setResponse(BallSplitResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
                .build()
        val (code, newCount) = physicsManager.handleSplit(actor.state, playerEntity, System.currentTimeMillis())
        return BallRoomSplitAnswer.newBuilder()
            .setResponse(BallSplitResp.newBuilder().setCode(code).setNewCellCount(newCount).build())
            .build()
    }

    /*
     功能：处理玩家 W 吐孢子请求。
     */
    fun handleEject(actor: BallRoomActor, ask: BallRoomEjectAsk): BallRoomEjectAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return BallRoomEjectAnswer.newBuilder()
                .setResponse(BallEjectResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
                .build()
        }
        val playerEntity = actor.state.playerId2EntityMap[ask.playerId]
            ?: return BallRoomEjectAnswer.newBuilder()
                .setResponse(BallEjectResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
                .build()
        val (code, ejectedCount) = physicsManager.handleEject(actor.state, playerEntity, System.currentTimeMillis())
        return BallRoomEjectAnswer.newBuilder()
            .setResponse(BallEjectResp.newBuilder().setCode(code).setEjectedCount(ejectedCount).build())
            .build()
    }

    /*
     功能：处理玩家主动退出球球房间（放弃本局奖励、移除场上分身并注销 Center 路由；无真人剩余时自动提前销毁房间）。
     */
    suspend fun handleLeaveRoom(actor: BallRoomActor, ask: BallRoomLeaveAsk): BallRoomLeaveAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return BallRoomLeaveAnswer.newBuilder()
                .setResponse(BallLeaveRoomResp.newBuilder().setCode(ErrorCode.ErrOk).build())
                .build()
        }
        val state = actor.state
        val playerEntity = state.playerId2EntityMap.remove(ask.playerId)
        if (playerEntity != null) {
            for (cellId in playerEntity.cellIdSet.toList()) {
                val cell = state.entityId2CellMap[cellId] ?: continue
                aoiGridManager.removeCell(state, cell)
            }
            Cluster.postCenter { stub ->
                stub.ballPlayerLeftRoom(
                    CenterBallPlayerLeftRoomAsk.newBuilder()
                        .setRoomId(state.roomId)
                        .setPlayerId(ask.playerId)
                        .build(),
                )
            }
        }
        val hasRemainingHumans = state.playerId2EntityMap.values.any { !it.isBot }
        if (!hasRemainingHumans) {
            state.finished = true
            state.tickJob?.cancel()
            state.tickJob = null
            Cluster.postCenter { stub ->
                stub.ballRoomFinished(
                    CenterBallRoomFinishedAsk.newBuilder()
                        .setRoomId(state.roomId)
                        .build(),
                )
            }
            actor.close()
        }
        return BallRoomLeaveAnswer.newBuilder()
            .setResponse(BallLeaveRoomResp.newBuilder().setCode(ErrorCode.ErrOk).build())
            .build()
    }

    /*
     功能：处理玩家断线重连恢复球球房间：刷新 gameNodeId、解除 AI 托管并下发全量 AOI 视野快照。
     */
    fun handleReconnect(actor: BallRoomActor, ask: BallRoomReconnectAsk): BallRoomReconnectAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return BallRoomReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.BallRoomNotFound).build()
        }
        val state = actor.state
        val playerEntity = state.playerId2EntityMap[ask.playerId]
            ?: return BallRoomReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.BallRoomNotFound).build()
        playerEntity.gameNodeId = NodeId(ask.newGameNodeId)
        playerEntity.online = true
        playerEntity.aiTakeover = false
        playerEntity.lastVisibleEntityIdSet = hashSetOf()
        syncManager.pushFullSnapshot(state, playerEntity, System.currentTimeMillis())
        return BallRoomReconnectAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理玩家断线通知：不毁房，立即切入 AI 保命托管模式保留当前质量与排名。
     */
    fun handleDisconnect(actor: BallRoomActor, ask: BallRoomDisconnectAsk): BallRoomDisconnectAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return BallRoomDisconnectAnswer.newBuilder().setOk(true).build()
        }
        val playerEntity = actor.state.playerId2EntityMap[ask.playerId]
        if (playerEntity != null) {
            playerEntity.online = false
            playerEntity.aiTakeover = true
        }
        return BallRoomDisconnectAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：读取球球房间最近 50 条房间聊天记录。
     */
    fun handleChatHistory(actor: BallRoomActor, ask: BallRoomChatHistoryAsk): BallRoomChatHistoryAnswer {
        if (!actor.hasState() || actor.state.finished || !actor.state.playerId2EntityMap.containsKey(ask.playerId)) {
            return BallRoomChatHistoryAnswer.newBuilder()
                .setResponse(
                    ChatHistoryResp.newBuilder()
                        .setCode(ErrorCode.ChatNotInRoom)
                        .setChannel(ChatChannel.ChatRoom)
                        .build(),
                )
                .build()
        }
        val resp = ChatHistoryResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setChannel(ChatChannel.ChatRoom)
            .addAllMessages(actor.state.chatHistory)
            .build()
        return BallRoomChatHistoryAnswer.newBuilder().setResponse(resp).build()
    }

    /*
     功能：在球球房间频道发言并向房内全部在线真人广播。
     */
    fun handleChatSend(actor: BallRoomActor, ask: BallRoomChatSendAsk): BallRoomChatSendAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return BallRoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
                .build()
        }
        val state = actor.state
        val sender = state.playerId2EntityMap[ask.playerId]
            ?: return BallRoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
                .build()
        val content = ask.request.content.trim()
        if (content.isEmpty()) {
            return BallRoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatEmptyContent).build())
                .build()
        }
        if (content.length > ChatConfigModule.chatMaxContentLen) {
            return BallRoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatTooLong).build())
                .build()
        }
        val chatMessage = ChatMessage.newBuilder()
            .setMsgUid(idService.newChatId())
            .setChannel(ChatChannel.ChatRoom)
            .setSenderId(sender.playerId)
            .setSenderName(sender.nickname)
            .setTargetId(state.roomId)
            .setContent(content)
            .setTimestamp(GameClock.nowMillis())
            .build()
        state.chatHistory.addLast(chatMessage)
        while (state.chatHistory.size > ChatConfigModule.chatHistoryLimit) {
            state.chatHistory.removeFirst()
        }
        syncManager.broadcastToOnlineHumans(state, ChatMessagePush.newBuilder().setMessage(chatMessage).build())
        return BallRoomChatSendAnswer.newBuilder()
            .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build())
            .build()
    }

    /*
     功能：Room 节点优雅停服时安全销毁球球房，对赏金场未完局玩家全额退回门票豆与加成券（离线玩家走系统退费邮件）。
     */
    suspend fun handleShutdown(actor: BallRoomActor, ask: BallRoomShutdownAsk) {
        if (!actor.hasState()) {
            actor.close()
            return
        }
        val state = actor.state
        if (state.finished) {
            actor.close()
            return
        }
        state.finished = true
        state.tickJob?.cancel()
        state.tickJob = null

        val humanEntities = state.playerId2EntityMap.values.filter { !it.isBot }
        val endedAtMillis = GameClock.nowMillis()
        for (human in humanEntities) {
            var deliveredOnline = false
            val gameNodeId = human.gameNodeId
            if (human.online && gameNodeId != null) {
                val settleAns = Cluster.callGame(gameNodeId) { stub ->
                    stub.notifyBallGameSettle(
                        GameBallSettleAsk.newBuilder()
                            .setPlayerId(human.playerId)
                            .setRoomId(state.roomId)
                            .setTierId(state.tierId)
                            .setTierName(state.tierName)
                            .setEndedAtMillis(endedAtMillis)
                            .setRefundEntryFee(true)
                            .setRefundBeans(human.entryBeans)
                            .setRefundBoostMass(human.boostMass)
                            .build(),
                    )
                }
                deliveredOnline = settleAns != null && settleAns.online
            }
            if (!deliveredOnline && (human.entryBeans > 0L || human.boostMass > 0)) {
                val mailAsk = CenterMailSendPlayerAsk.newBuilder()
                    .addTargetPlayerIds(human.playerId)
                    .setTemplateKey(MailConfigModule.TEMPLATE_BALL_SHUTDOWN_REFUND)
                if (human.entryBeans > 0L) {
                    mailAsk.addRewards(
                        MailRewardItem.newBuilder()
                            .setItemId(ItemConfigModule.ITEM_BEANS)
                            .setCount(human.entryBeans)
                            .build(),
                    )
                }
                if (human.boostMass > 0) {
                    mailAsk.addRewards(
                        MailRewardItem.newBuilder()
                            .setItemId(BallConfigModule.BOOST_VOUCHER_ITEM_ID)
                            .setCount(1L)
                            .build(),
                    )
                }
                Cluster.callCenter { stub -> stub.mailSendPlayer(mailAsk.build()) }
            }
        }
        Cluster.postCenter { stub ->
            stub.ballRoomFinished(
                CenterBallRoomFinishedAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .addAllPlayerIds(humanEntities.map { it.playerId })
                    .build(),
            )
        }
        logger.info { "球球房间停服安全退费关闭: roomId=${state.roomId}, reason=${ask.reason}" }
        actor.close()
    }

    private suspend fun finishRoundAndSettle(actor: BallRoomActor, state: BallRoomActorState, nowMs: Long) {
        if (state.finished) {
            return
        }
        state.finished = true
        state.tickJob?.cancel()
        state.tickJob = null

        val rankings = syncManager.buildSortedRankings(state)
        val top10 = rankings.take(10)
        val totalPlayers = rankings.size.coerceAtLeast(1)
        val endedAtMillis = GameClock.nowMillis()
        val humanIds = ArrayList<Long>()

        for (entry in rankings) {
            val playerEntity = state.playerId2EntityMap[entry.playerId] ?: continue
            if (playerEntity.isBot) {
                continue
            }
            humanIds.add(playerEntity.playerId)
            val rewardRule = BallConfigModule.resolveRankReward(state.tierId, entry.rank, totalPlayers)

            var settledOnline = false
            val gameNodeId = playerEntity.gameNodeId
            if (playerEntity.online && gameNodeId != null) {
                val settleAns = Cluster.callGame(gameNodeId) { stub ->
                    stub.notifyBallGameSettle(
                        GameBallSettleAsk.newBuilder()
                            .setPlayerId(playerEntity.playerId)
                            .setRoomId(state.roomId)
                            .setTierId(state.tierId)
                            .setTierName(state.tierName)
                            .setRank(entry.rank)
                            .setTotalPlayers(totalPlayers)
                            .setFinalMass(entry.totalMass)
                            .setMaxMass(playerEntity.maxMass)
                            .setKillCount(playerEntity.killCount)
                            .setFoodCount(playerEntity.foodCount)
                            .setRewardBeans(rewardRule.rewardBeans)
                            .setScoreDelta(rewardRule.scoreDelta)
                            .setRewardItemId(rewardRule.rewardItemId)
                            .setRewardItemCount(rewardRule.rewardItemCount)
                            .setEndedAtMillis(endedAtMillis)
                            .addAllFinalTopRanks(top10)
                            .build(),
                    )
                }
                settledOnline = settleAns != null && settleAns.online
            }

            if (!settledOnline && (rewardRule.rewardBeans > 0L || (rewardRule.rewardItemId > 0 && rewardRule.rewardItemCount > 0L))) {
                // 通道 B：玩家离线完局，通过系统邮件补发豆子与宝箱道具，确保零丢奖
                val mailBuilder = CenterMailSendPlayerAsk.newBuilder()
                    .addTargetPlayerIds(playerEntity.playerId)
                    .setTemplateKey(MailConfigModule.TEMPLATE_BALL_OFFLINE_SETTLE)
                    .setTitle("球球大作战第 ${entry.rank} 名离线奖励")
                    .setContent(
                        "您在「${state.tierName}」球球大作战中最终获得第 ${entry.rank}/$totalPlayers 名（最高质量 ${playerEntity.maxMass}，吞噬 ${playerEntity.killCount} 人），因对局结束时离线，系统已通过邮件补发本局奖励，请及时领取！",
                    )
                if (rewardRule.rewardBeans > 0L) {
                    mailBuilder.addRewards(
                        MailRewardItem.newBuilder()
                            .setItemId(ItemConfigModule.ITEM_BEANS)
                            .setCount(rewardRule.rewardBeans)
                            .build(),
                    )
                }
                if (rewardRule.rewardItemId > 0 && rewardRule.rewardItemCount > 0L) {
                    mailBuilder.addRewards(
                        MailRewardItem.newBuilder()
                            .setItemId(rewardRule.rewardItemId)
                            .setCount(rewardRule.rewardItemCount)
                            .build(),
                    )
                }
                Cluster.callCenter { stub -> stub.mailSendPlayer(mailBuilder.build()) }
            }
        }

        Cluster.postCenter { stub ->
            stub.ballRoomFinished(
                CenterBallRoomFinishedAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .addAllPlayerIds(humanIds)
                    .build(),
            )
        }
        logger.info {
            "球球大作战对局结束并完成双通道结算: roomId=${state.roomId}, tierId=${state.tierId}, humans=${humanIds.size}, elapsedMs=${nowMs - state.startPhysicalMs}"
        }
        actor.close()
    }

    private fun processRespawns(state: BallRoomActorState, nowMs: Long) {
        val baseMass = BallConfigModule.baseMass.toFloat()
        for (playerEntity in state.playerId2EntityMap.values) {
            if (playerEntity.isDead && playerEntity.respawnAtMs > 0L && nowMs >= playerEntity.respawnAtMs) {
                physicsManager.spawnPlayerAtSafeLocation(state, playerEntity, baseMass, nowMs)
            }
        }
    }

    private fun scheduleNextTick(actor: BallRoomActor, state: BallRoomActorState) {
        if (state.finished) {
            return
        }
        val expectedTickSeq = state.tickSeq
        val roomActorId = actor.actorId
        state.tickJob = CoroutineScope(Dispatcher.Scheduler).launch(
            CallOriginContext(CallOrigin.formatComponent("BallRoomLifecycleManager.tick")),
        ) {
            delay(TICK_INTERVAL_MS)
            actorManagerService.postProto(
                roomActorId,
                BallRoomTickAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .setTickSeq(expectedTickSeq)
                    .build(),
            )
        }
    }
}
