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
        ballRoomActor: BallRoomActor,
        ballRoomCreateAsk: BallRoomCreateAsk,
        startTickLoop: Boolean = true,
        random: Random = Random.Default,
    ): BallRoomCreateAnswer {
        val tierConfig = BallConfigModule.getEnabledTier(ballRoomCreateAsk.tierId)
            ?: return BallRoomCreateAnswer.newBuilder().setOk(false).setMessage("球球场次不存在或未开放").build()
        val nowMs = System.currentTimeMillis()
        val endMs = nowMs + tierConfig.roundDurationSec * 1000L
        val state = BallRoomActorState(
            roomId = ballRoomCreateAsk.roomId,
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
        ballRoomActor.state = state
        ballRoomActor.onClose {
            state.tickJob?.cancel()
            state.tickJob = null
        }

        // 1. 生成常驻食物与绿刺
        physicsManager.replenishFoods(state, random)
        physicsManager.replenishViruses(state, nowMs, forceAll = true, random = random)

        // 2. 生成全部参战真人玩家（首命应用开局质量加成券）
        val baseMass = BallConfigModule.baseMass.toFloat()
        for ((index, participant) in ballRoomCreateAsk.participantsList.withIndex()) {
            val brief = participant.brief
            val playerEntity = BallPlayerEntity(
                playerId = brief.playerId,
                nickname = brief.nickname,
                colorIndex = (index + random.nextInt(16)) % 16,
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
        val botCount = (tierConfig.targetPlayerCount - ballRoomCreateAsk.participantsCount).coerceAtLeast(0)
        for (botIndex in 0 until botCount) {
            val botId = -(botIndex + 1L)
            val botEntity = BallPlayerEntity(
                playerId = botId,
                nickname = botAiManager.botNameForIndex(botIndex),
                colorIndex = (botIndex * 3 + 5) % 16,
                isBot = true,
                aiPersonality = botIndex % 3,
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
            scheduleNextTick(ballRoomActor, state)
        }

        logger.info {
            "球球房间创建完成: roomId=${state.roomId}, tierId=${state.tierId}, humans=${ballRoomCreateAsk.participantsCount}, bots=$botCount, mapSize=${state.mapSize}"
        }
        return BallRoomCreateAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：处理 20Hz 防积压物理拍（物理推进、4分片 AI、碰撞与复活、10Hz AOI 同步、1Hz 榜单同步与局终结算）。
     */
    suspend fun handleTick(ballRoomActor: BallRoomActor, ballRoomTickAsk: BallRoomTickAsk) {
        if (!ballRoomActor.hasState()) {
            return
        }
        val state = ballRoomActor.state
        if (state.finished || ballRoomTickAsk.tickSeq != state.tickSeq) {
            return
        }
        val nowMs = System.currentTimeMillis()
        if (nowMs >= state.endPhysicalMs) {
            finishRoundAndSettle(ballRoomActor, state, nowMs)
            return
        }

        state.tickSeq++
        // 1. 4 分片错峰 AI 决策（含断线托管真人）
        botAiManager.stepAiShard(state, nowMs)

        // 2. 权威物理与网格碰撞判定
        physicsManager.stepPhysicsTick(
            state = state,
            deltaSeconds = DT_SEC,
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

        scheduleNextTick(ballRoomActor, state)
    }

    /*
     功能：处理玩家高频转向输入 BallRoomMoveDirAsk。
     */
    fun handleMoveDir(ballRoomActor: BallRoomActor, ballRoomMoveDirAsk: BallRoomMoveDirAsk): BallRoomMoveDirAnswer {
        // 1. 校验房间状态与目标玩家归属
        if (!ballRoomActor.hasState() || ballRoomActor.state.finished) {
            return BallRoomMoveDirAnswer.newBuilder().setCode(ErrorCode.BallRoomNotFound).build()
        }
        val playerEntity = ballRoomActor.state.playerId2EntityMap[ballRoomMoveDirAsk.playerId]
            ?: return BallRoomMoveDirAnswer.newBuilder().setCode(ErrorCode.BallRoomNotFound).build()

        // 2. 归一化方向向量并更新玩家移动速度比例
        val directionLength = hypot(ballRoomMoveDirAsk.dirX, ballRoomMoveDirAsk.dirY)
        if (directionLength > 0.001f) {
            playerEntity.dirX = ballRoomMoveDirAsk.dirX / directionLength
            playerEntity.dirY = ballRoomMoveDirAsk.dirY / directionLength
        }
        playerEntity.speedRatio = ballRoomMoveDirAsk.speedRatio.coerceIn(0f, 1f)
        return BallRoomMoveDirAnswer.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理玩家 Space 分身弹射请求。
     */
    fun handleSplit(ballRoomActor: BallRoomActor, ballRoomSplitAsk: BallRoomSplitAsk): BallRoomSplitAnswer {
        // 1. 校验房间状态并定位玩家实体
        if (!ballRoomActor.hasState() || ballRoomActor.state.finished) {
            return BallRoomSplitAnswer.newBuilder()
                .setResponse(BallSplitResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
                .build()
        }
        val playerEntity = ballRoomActor.state.playerId2EntityMap[ballRoomSplitAsk.playerId]
            ?: return BallRoomSplitAnswer.newBuilder()
                .setResponse(BallSplitResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
                .build()

        // 2. 委托物理引擎执行分裂并封装响应结果
        val (code, newCount) = physicsManager.handleSplit(ballRoomActor.state, playerEntity, System.currentTimeMillis())
        return BallRoomSplitAnswer.newBuilder()
            .setResponse(BallSplitResp.newBuilder().setCode(code).setNewCellCount(newCount).build())
            .build()
    }

    /*
     功能：处理玩家 W 吐孢子请求。
     */
    fun handleEject(ballRoomActor: BallRoomActor, ballRoomEjectAsk: BallRoomEjectAsk): BallRoomEjectAnswer {
        // 1. 校验房间状态并定位玩家实体
        if (!ballRoomActor.hasState() || ballRoomActor.state.finished) {
            return BallRoomEjectAnswer.newBuilder()
                .setResponse(BallEjectResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
                .build()
        }
        val playerEntity = ballRoomActor.state.playerId2EntityMap[ballRoomEjectAsk.playerId]
            ?: return BallRoomEjectAnswer.newBuilder()
                .setResponse(BallEjectResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
                .build()

        // 2. 委托物理引擎喷射孢子并封装响应结果
        val (code, ejectedCount) = physicsManager.handleEject(ballRoomActor.state, playerEntity, System.currentTimeMillis())
        return BallRoomEjectAnswer.newBuilder()
            .setResponse(BallEjectResp.newBuilder().setCode(code).setEjectedCount(ejectedCount).build())
            .build()
    }

    /*
     功能：处理玩家主动退出球球房间（放弃本局奖励、移除场上分身并注销 Center 路由；无真人剩余时自动提前销毁房间）。
     */
    suspend fun handleLeaveRoom(ballRoomActor: BallRoomActor, ballRoomLeaveAsk: BallRoomLeaveAsk): BallRoomLeaveAnswer {
        // 1. 校验房间状态，若已结束则幂等返回成功
        if (!ballRoomActor.hasState() || ballRoomActor.state.finished) {
            return BallRoomLeaveAnswer.newBuilder()
                .setResponse(BallLeaveRoomResp.newBuilder().setCode(ErrorCode.ErrOk).build())
                .build()
        }
        val state = ballRoomActor.state

        // 2. 移除玩家所有场上分身并通知 Center 注销其房间路由
        val playerEntity = state.playerId2EntityMap.remove(ballRoomLeaveAsk.playerId)
        if (playerEntity != null) {
            for (cellId in playerEntity.cellIdSet.toList()) {
                val cell = state.entityId2CellMap[cellId] ?: continue
                aoiGridManager.removeCell(state, cell)
            }
            Cluster.postCenter { stub ->
                stub.ballPlayerLeftRoom(
                    CenterBallPlayerLeftRoomAsk.newBuilder()
                        .setRoomId(state.roomId)
                        .setPlayerId(ballRoomLeaveAsk.playerId)
                        .build(),
                )
            }
        }

        // 3. 若房内已无存活真人则提前结束房间、通知 Center 并关闭 Actor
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
            ballRoomActor.close()
        }
        return BallRoomLeaveAnswer.newBuilder()
            .setResponse(BallLeaveRoomResp.newBuilder().setCode(ErrorCode.ErrOk).build())
            .build()
    }

    /*
     功能：处理玩家断线重连恢复球球房间：刷新 gameNodeId、解除 AI 托管并下发全量 AOI 视野快照。
     */
    fun handleReconnect(ballRoomActor: BallRoomActor, ballRoomReconnectAsk: BallRoomReconnectAsk): BallRoomReconnectAnswer {
        // 1. 校验房间状态并查找重连玩家实体
        if (!ballRoomActor.hasState() || ballRoomActor.state.finished) {
            return BallRoomReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.BallRoomNotFound).build()
        }
        val state = ballRoomActor.state
        val playerEntity = state.playerId2EntityMap[ballRoomReconnectAsk.playerId]
            ?: return BallRoomReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.BallRoomNotFound).build()

        // 2. 刷新节点路由、解除 AI 托管并重推全量 AOI 快照
        playerEntity.gameNodeId = NodeId(ballRoomReconnectAsk.newGameNodeId)
        playerEntity.online = true
        playerEntity.aiTakeover = false
        playerEntity.lastVisibleEntityIdSet = hashSetOf()
        syncManager.pushFullSnapshot(state, playerEntity, System.currentTimeMillis())
        return BallRoomReconnectAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理玩家断线通知：不毁房，立即切入 AI 保命托管模式保留当前质量与排名。
     */
    fun handleDisconnect(ballRoomActor: BallRoomActor, ballRoomDisconnectAsk: BallRoomDisconnectAsk): BallRoomDisconnectAnswer {
        if (!ballRoomActor.hasState() || ballRoomActor.state.finished) {
            return BallRoomDisconnectAnswer.newBuilder().setOk(true).build()
        }
        val playerEntity = ballRoomActor.state.playerId2EntityMap[ballRoomDisconnectAsk.playerId]
        if (playerEntity != null) {
            playerEntity.online = false
            playerEntity.aiTakeover = true
        }
        return BallRoomDisconnectAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：读取球球房间最近 50 条房间聊天记录。
     */
    fun handleChatHistory(ballRoomActor: BallRoomActor, ballRoomChatHistoryAsk: BallRoomChatHistoryAsk): BallRoomChatHistoryAnswer {
        // 1. 校验房间状态与玩家是否在房内
        if (!ballRoomActor.hasState() || ballRoomActor.state.finished || !ballRoomActor.state.playerId2EntityMap.containsKey(ballRoomChatHistoryAsk.playerId)) {
            return BallRoomChatHistoryAnswer.newBuilder()
                .setResponse(
                    ChatHistoryResp.newBuilder()
                        .setCode(ErrorCode.ChatNotInRoom)
                        .setChannel(ChatChannel.ChatRoom)
                        .build(),
                )
                .build()
        }

        // 2. 组装并返回房间聊天历史列表
        val chatHistoryResp = ChatHistoryResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setChannel(ChatChannel.ChatRoom)
            .addAllMessages(ballRoomActor.state.chatHistory)
            .build()
        return BallRoomChatHistoryAnswer.newBuilder().setResponse(chatHistoryResp).build()
    }

    /*
     功能：在球球房间频道发言并向房内全部在线真人广播。
     */
    fun handleChatSend(ballRoomActor: BallRoomActor, ballRoomChatSendAsk: BallRoomChatSendAsk): BallRoomChatSendAnswer {
        // 1. 校验房间状态、发言玩家归属与聊天内容长度
        if (!ballRoomActor.hasState() || ballRoomActor.state.finished) {
            return BallRoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
                .build()
        }
        val state = ballRoomActor.state
        val sender = state.playerId2EntityMap[ballRoomChatSendAsk.playerId]
            ?: return BallRoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
                .build()
        val content = ballRoomChatSendAsk.request.content.trim()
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

        // 2. 构建聊天消息并写入定长环形历史队列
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

        // 3. 向房内全部在线真人广播消息并返回成功
        syncManager.broadcastToOnlineHumans(state, ChatMessagePush.newBuilder().setMessage(chatMessage).build())
        return BallRoomChatSendAnswer.newBuilder()
            .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build())
            .build()
    }

    /*
     功能：Room 节点优雅停服时安全销毁球球房，对赏金场未完局玩家全额退回门票豆与加成券（离线玩家走系统退费邮件）。
     */
    suspend fun handleShutdown(ballRoomActor: BallRoomActor, ballRoomShutdownAsk: BallRoomShutdownAsk) {
        // 1. 校验房间状态并标记结束，取消后续物理 Tick 调度
        if (!ballRoomActor.hasState()) {
            ballRoomActor.close()
            return
        }
        val state = ballRoomActor.state
        if (state.finished) {
            ballRoomActor.close()
            return
        }
        state.finished = true
        state.tickJob?.cancel()
        state.tickJob = null

        // 2. 遍历全部真人玩家执行退费（在线直退 Game，离线补发系统退费邮件）
        val humanEntities = state.playerId2EntityMap.values.filter { !it.isBot }
        val endedAtMillis = GameClock.nowMillis()
        for (human in humanEntities) {
            var deliveredOnline = false
            val gameNodeId = human.gameNodeId
            if (human.online && gameNodeId != null) {
                val settleAnswer = Cluster.callGame(gameNodeId) { stub ->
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
                deliveredOnline = settleAnswer != null && settleAnswer.online
            }
            if (!deliveredOnline && (human.entryBeans > 0L || human.boostMass > 0)) {
                val mailAskBuilder = CenterMailSendPlayerAsk.newBuilder()
                    .addTargetPlayerIds(human.playerId)
                    .setTemplateKey(MailConfigModule.TEMPLATE_BALL_SHUTDOWN_REFUND)
                if (human.entryBeans > 0L) {
                    mailAskBuilder.addRewards(
                        MailRewardItem.newBuilder()
                            .setItemId(ItemConfigModule.ITEM_BEANS)
                            .setCount(human.entryBeans)
                            .build(),
                    )
                }
                if (human.boostMass > 0) {
                    mailAskBuilder.addRewards(
                        MailRewardItem.newBuilder()
                            .setItemId(BallConfigModule.BOOST_VOUCHER_ITEM_ID)
                            .setCount(1L)
                            .build(),
                    )
                }
                Cluster.callCenter { stub -> stub.mailSendPlayer(mailAskBuilder.build()) }
            }
        }

        // 3. 通知 Center 清理房间与玩家路由并关闭房间 Actor
        Cluster.postCenter { stub ->
            stub.ballRoomFinished(
                CenterBallRoomFinishedAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .addAllPlayerIds(humanEntities.map { it.playerId })
                    .build(),
            )
        }
        logger.info { "球球房间停服安全退费关闭: roomId=${state.roomId}, reason=${ballRoomShutdownAsk.reason}" }
        ballRoomActor.close()
    }

    private suspend fun finishRoundAndSettle(ballRoomActor: BallRoomActor, state: BallRoomActorState, nowMs: Long) {
        // 1. 幂等标记对局结束并停止物理 Tick，生成最终排名榜单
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

        // 2. 按排名为全部真人玩家执行在线结算或离线邮件补发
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
                val settleAnswer = Cluster.callGame(gameNodeId) { stub ->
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
                settledOnline = settleAnswer != null && settleAnswer.online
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

        // 3. 通知 Center 注销房间并关闭房间 Actor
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
        ballRoomActor.close()
    }

    private fun processRespawns(state: BallRoomActorState, nowMs: Long) {
        val baseMass = BallConfigModule.baseMass.toFloat()
        for (playerEntity in state.playerId2EntityMap.values) {
            if (playerEntity.isDead && playerEntity.respawnAtMs > 0L && nowMs >= playerEntity.respawnAtMs) {
                physicsManager.spawnPlayerAtSafeLocation(state, playerEntity, baseMass, nowMs)
            }
        }
    }

    private fun scheduleNextTick(ballRoomActor: BallRoomActor, state: BallRoomActorState) {
        // 1. 房间已结束则停止调度，否则捕获当前期望帧序号
        if (state.finished) {
            return
        }
        val expectedTickSeq = state.tickSeq
        val roomActorId = ballRoomActor.actorId

        // 2. 启动单次延迟协程，在 50ms 后向房间 Actor 投递下一拍 Tick 消息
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
