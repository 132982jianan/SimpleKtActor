package game.room.modules.mj.manager

import com.google.protobuf.Message
import game.common.actor.Actor
import game.common.db.DbMjReplay
import game.common.db.model.MjReplayInitialHand
import game.common.db.model.MjReplayParticipant
import game.common.modules.chat.config.ChatConfigModule
import game.common.modules.id.IdService
import game.common.modules.mj.MjReplayArchiveService
import game.common.modules.mj.config.MjConfigModule
import game.common.nacos.NodeId
import game.common.proto.ClientMsgProtocol
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatMessage
import game.proto.ChatMessagePush
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.MjClaimPrompt
import game.proto.MjEndType
import game.proto.MjGameOverPush
import game.proto.MjPhase
import game.proto.MjPlayerStatusPush
import game.proto.MjRoomSnapshotPush
import game.proto.MjSettleDetail
import game.room.modules.mj.model.MjHuEvalResult
import game.room.modules.mj.model.MjRoomActorId
import game.room.modules.mj.model.MjRoomActorState
import game.room.modules.mj.model.MjRoomPlayerState
import game.rpc.proto.CenterMjRoomFinishedAsk
import game.rpc.proto.GameMjSettleAsk
import game.rpc.proto.GamePushPlayerAsk
import game.rpc.proto.MjRoomCreateAnswer
import game.rpc.proto.MjRoomCreateAsk
import game.rpc.proto.MjRoomPlayerOfflineAnswer
import game.rpc.proto.MjRoomPlayerOfflineAsk
import game.rpc.proto.MjRoomPlayerReconnectAnswer
import game.rpc.proto.MjRoomPlayerReconnectAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import java.math.BigInteger
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/*
 功能：经典大众麻将建房发牌、防透视私有快照构建、断线重连/离线、房间聊天、终局回放归档与两阶段豆子守恒结算管理器。
 */
object MjRoomLifecycleManager : IService {
    private val logger = KotlinLogging.logger {}

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val mjReplayArchiveService: MjReplayArchiveService
        get() = SingletonFactory.getInst(MjReplayArchiveService::class.java)

    private val mjRuleManager: MjRuleManager
        get() = SingletonFactory.getInst(MjRuleManager::class.java)

    private val mjRoomPlayManager: MjRoomPlayManager
        get() = SingletonFactory.getInst(MjRoomPlayManager::class.java)

    private val mjRoomTimerManager: MjRoomTimerManager
        get() = SingletonFactory.getInst(MjRoomTimerManager::class.java)

    /*
     功能：初始化四人麻将纯内存房间、随机定庄发牌并向四家分别私发防透视初始快照。
     */
    suspend fun handleCreate(
        actor: Actor<MjRoomActorId, MjRoomActorState>,
        request: MjRoomCreateAsk,
    ): MjRoomCreateAnswer {
        if (request.playersList.size != 4) {
            actor.close()
            return MjRoomCreateAnswer.newBuilder().setOk(false).setMessage("麻将房间必须恰好包含 4 名玩家").build()
        }
        val tierConfig = MjConfigModule.getTierById(request.tierId)
        if (tierConfig == null) {
            actor.close()
            return MjRoomCreateAnswer.newBuilder().setOk(false).setMessage("未知麻将场次: ${request.tierId}").build()
        }

        val state = MjRoomActorState(
            roomId = actor.actorId.roomId,
            replayId = idService.newMjReplayId(),
            tierId = tierConfig.tierId,
            tierName = tierConfig.name,
            baseScore = tierConfig.baseScore,
            maxMultiplier = tierConfig.maxMultiplier,
            scoreWinDelta = tierConfig.scoreWinDelta,
            scoreLoseDelta = tierConfig.scoreLoseDelta,
        )
        for (initPlayer in request.playersList) {
            val playerState = MjRoomPlayerState(
                seat = initPlayer.seat,
                brief = initPlayer.brief,
                gameNodeId = NodeId(initPlayer.gameNodeId),
                online = true,
                trustee = false,
            )
            state.seat2PlayerStateMap[playerState.seat] = playerState
            state.playerId2SeatMap[playerState.playerId] = playerState.seat
        }
        actor.state = state

        val dealerSeat = Random.nextInt(4)
        dealInitialHands(state, dealerSeat = dealerSeat)
        logger.info {
            "MjRoomActor 创建完成: roomId=${state.roomId}, tierId=${state.tierId}, dealerSeat=$dealerSeat, players=${state.playerId2SeatMap.keys}"
        }
        return MjRoomCreateAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：洗 136 张牌并从牌头按庄家 14 张、闲家各 13 张发牌，开启庄家首回合倒计时并向四家私发初始快照。
     */
    fun dealInitialHands(
        state: MjRoomActorState,
        dealerSeat: Int,
        deckOverride: List<Int>? = null,
        pushSnapshots: Boolean = true,
    ) {
        val deck = if (deckOverride != null && deckOverride.size == MjRuleManager.TOTAL_TILES) {
            deckOverride
        } else {
            mjRuleManager.createShuffledDeck()
        }

        state.wallTiles.clear()
        state.wallTiles.addAll(deck)
        state.wallHeadIndex = 0
        state.wallTailIndex = MjRuleManager.TOTAL_TILES - 1
        state.dealerSeat = dealerSeat
        state.phase = MjPhase.MjPhaseWaitDiscard
        state.currentTurnSeat = dealerSeat
        state.lastDiscardSeat = -1
        state.lastDiscardTile = -1
        state.gangDrawFlag = false
        state.lastWallTileDrawnFlag = false
        state.anyMeldOccurred = false
        state.totalDiscardCount = 0
        state.claimWindow = null
        state.replayActions.clear()

        for (offset in 0..3) {
            val seat = (dealerSeat + offset) % 4
            val player = state.getPlayerBySeat(seat) ?: continue
            val dealCount = if (seat == dealerSeat) {
                14
            } else {
                13
            }
            val dealtCards = ArrayList<Int>(dealCount)
            for (index in 0 until dealCount) {
                val drawn = state.drawFromHead()
                if (drawn != null) {
                    dealtCards.add(drawn)
                }
            }
            dealtCards.sort()
            player.isDealer = seat == dealerSeat
            player.handCards.clear()
            player.handCards.addAll(dealtCards)
            player.initialHandCards = dealtCards.toList()
            player.drawnTile = -1
            player.melds.clear()
            player.discards.clear()
            player.passHuLocked = false
            player.drawCount = 0
            player.discardCount = 0
        }

        state.initialWallCount = state.wallRemainCount
        mjRoomTimerManager.scheduleDiscardTurn(state)

        if (pushSnapshots) {
            for (player in state.orderedPlayers()) {
                if (player.online) {
                    postGamePushToPlayer(player, buildSnapshotForPlayer(state, player))
                }
            }
        }
    }

    /*
     功能：处理玩家断线重连进入麻将房间：更新最新 Game 节点、自动解除托管、通知他家在线并私发防透视全量快照。
     */
    fun handleReconnect(
        actor: Actor<MjRoomActorId, MjRoomActorState>,
        request: MjRoomPlayerReconnectAsk,
    ): MjRoomPlayerReconnectAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return MjRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.MjRoomNotFound).build()
        }
        val state = actor.state
        val player = state.getPlayerById(request.playerId)
            ?: return MjRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.MjRoomNotFound).build()

        player.gameNodeId = NodeId(request.newGameNodeId)
        player.brief = request.latestBrief
        player.online = true

        if (player.trustee) {
            mjRoomTimerManager.setPlayerTrustee(state, player, enabled = false)
            if (state.phase == MjPhase.MjPhaseWaitDiscard && state.currentTurnSeat == player.seat) {
                mjRoomTimerManager.scheduleDiscardTurn(state)
            }
        }

        val statusPush = MjPlayerStatusPush.newBuilder()
            .setRoomId(state.roomId)
            .setSeat(player.seat)
            .setPlayerId(player.playerId)
            .setOnline(true)
            .build()
        for (other in state.orderedPlayers()) {
            if (other.playerId != player.playerId && other.online) {
                postGamePushToPlayer(other, statusPush)
            }
        }

        postGamePushToPlayer(player, buildSnapshotForPlayer(state, player))
        logger.info { "麻将玩家重连成功: roomId=${state.roomId}, playerId=${request.playerId}, newGame=${request.newGameNodeId}" }
        return MjRoomPlayerReconnectAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理玩家断线离线：标记离线、广播他家并切入托管代打。
     */
    fun handleOffline(
        actor: Actor<MjRoomActorId, MjRoomActorState>,
        request: MjRoomPlayerOfflineAsk,
    ): MjRoomPlayerOfflineAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return MjRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.MjRoomNotFound).build()
        }
        val state = actor.state
        val player = state.getPlayerById(request.playerId)
            ?: return MjRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.MjRoomNotFound).build()

        player.online = false
        val statusPush = MjPlayerStatusPush.newBuilder()
            .setRoomId(state.roomId)
            .setSeat(player.seat)
            .setPlayerId(player.playerId)
            .setOnline(false)
            .build()
        for (other in state.orderedPlayers()) {
            if (other.playerId != player.playerId && other.online) {
                postGamePushToPlayer(other, statusPush)
            }
        }

        mjRoomTimerManager.setPlayerTrustee(state, player, enabled = true)
        logger.info { "麻将玩家离线并切入托管: roomId=${state.roomId}, playerId=${request.playerId}" }
        return MjRoomPlayerOfflineAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理麻将房间内聊天消息发送并广播给四家在线玩家。
     */
    fun handleRoomChatSend(
        state: MjRoomActorState,
        playerId: Long,
        request: ChatSendReq,
    ): ChatSendResp {
        val player = state.getPlayerById(playerId)
            ?: return ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build()

        val content = request.content.trim()
        if (content.isEmpty()) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatEmptyContent).build()
        }
        if (content.length > ChatConfigModule.chatMaxContentLen) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatTooLong).build()
        }

        val chatMsg = ChatMessage.newBuilder()
            .setMsgUid(idService.newChatId())
            .setChannel(ChatChannel.ChatRoom)
            .setSenderId(playerId)
            .setSenderName(player.brief.nickname)
            .setTargetId(state.roomId)
            .setContent(content)
            .setTimestamp(GameClock.nowMillis())
            .build()

        state.recentChats.addLast(chatMsg)
        while (state.recentChats.size > ChatConfigModule.chatHistoryLimit) {
            state.recentChats.removeFirst()
        }

        val push = ChatMessagePush.newBuilder().setMessage(chatMsg).build()
        broadcastToOnlinePlayers(state, push)
        return ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：读取麻将房间最近聊天历史。
     */
    fun handleRoomChatHistory(state: MjRoomActorState): ChatHistoryResp {
        return ChatHistoryResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setChannel(ChatChannel.ChatRoom)
            .setTargetId(state.roomId)
            .addAllMessages(state.recentChats)
            .build()
    }

    /*
     功能：为指定接收玩家构建防透视全量房间快照（仅下发本人暗手牌与待决响应提示，他家暗杠隐藏牌面）。
     */
    fun buildSnapshotForPlayer(state: MjRoomActorState, targetPlayer: MjRoomPlayerState): MjRoomSnapshotPush {
        val builder = MjRoomSnapshotPush.newBuilder()
            .setRoomId(state.roomId)
            .setTierId(state.tierId)
            .setTierName(state.tierName)
            .setBaseScore(state.baseScore)
            .setMaxMultiplier(state.maxMultiplier)
            .setPhase(state.phase)
            .setDealerSeat(state.dealerSeat)
            .setMySeat(targetPlayer.seat)
            .setWallRemainCount(state.wallRemainCount)
            .addAllMyCards(targetPlayer.handCards)
            .setMyDrawnTile(targetPlayer.drawnTile)
            .addAllSeats(state.orderedPlayers().map { seatPlayer ->
                seatPlayer.toSeatInfoProto(revealAnGang = seatPlayer.seat == targetPlayer.seat)
            })
            .setCurrentTurnSeat(state.currentTurnSeat)
            .setLastDiscardSeat(state.lastDiscardSeat)
            .setLastDiscardTile(state.lastDiscardTile)
            .setTurnRemainMs(state.remainingTurnMillis())
            .addAllRecentChats(state.recentChats)

        if (state.phase == MjPhase.MjPhaseWaitDiscard && state.currentTurnSeat == targetPlayer.seat) {
            builder.addAllSelfAnGangTiles(
                mjRuleManager.findSelfAnGangTiles(targetPlayer.handCards, state.wallRemainCount),
            )
            builder.addAllSelfBuGangTiles(
                mjRuleManager.findSelfBuGangTiles(targetPlayer.handCards, targetPlayer.melds, state.wallRemainCount),
            )
            builder.setCanSelfHu(mjRoomPlayManager.canPlayerSelfHuNow(state, targetPlayer))
        }

        val activeWindow = state.claimWindow
        if (activeWindow != null &&
            (state.phase == MjPhase.MjPhaseClaimWindow || state.phase == MjPhase.MjPhaseQiangGangWindow)
        ) {
            val myOption = activeWindow.seat2OptionMap[targetPlayer.seat]
            if (myOption != null && targetPlayer.seat !in activeWindow.seat2SubmittedMap) {
                builder.setPendingClaim(
                    MjClaimPrompt.newBuilder()
                        .setWindowKind(activeWindow.windowKind)
                        .setSourceSeat(activeWindow.sourceSeat)
                        .setTargetTile(activeWindow.targetTile)
                        .setRemainMs(activeWindow.remainingWindowMillis())
                        .setCanHu(myOption.canHu)
                        .setCanPeng(myOption.canPeng)
                        .setCanZhiGang(myOption.canZhiGang)
                        .addAllChiOptions(myOption.toChiOptionProtos())
                        .build(),
                )
            }
        }
        return builder.build()
    }

    /*
     功能：结束麻将牌局，注册 onClose 异步执行两阶段豆子守恒结算、归档 DbMjReplay 与终局广播，随后关闭 Actor。
     */
    fun finishGame(
        actor: Actor<MjRoomActorId, MjRoomActorState>,
        endType: MjEndType,
        loserSeat: Int,
        winningTile: Int,
        winnerSeat2EvalMap: Map<Int, MjHuEvalResult>,
    ) {
        val state = actor.state
        if (state.finished) {
            return
        }
        state.finished = true
        state.phase = MjPhase.MjPhaseFinished
        state.claimWindow = null
        state.currentTurnSeat = -1
        state.cancelTurnTimer()
        val endedAt = GameClock.now()

        actor.onClose {
            settleAndArchiveFinishedRoom(
                state = state,
                endType = endType,
                loserSeat = loserSeat,
                winningTile = winningTile,
                winnerSeat2EvalMap = winnerSeat2EvalMap,
                endedAt = endedAt,
            )
        }
        actor.close()
    }

    /*
     功能：向全桌在线玩家异步广播指定下行消息。
     */
    fun broadcastToOnlinePlayers(state: MjRoomActorState, message: Message) {
        for (player in state.orderedPlayers()) {
            if (player.online) {
                postGamePushToPlayer(player, message)
            }
        }
    }

    /*
     功能：向单个在线玩家异步推送指定下行消息。
     */
    fun postGamePushToPlayer(player: MjRoomPlayerState, message: Message) {
        Cluster.postGame(player.gameNodeId) { stub ->
            stub.pushToPlayer(
                GamePushPlayerAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setMsgId(ClientMsgProtocol.resolveOutboundMsgId(message))
                    .setBody(message.toByteString())
                    .build(),
            )
        }
    }

    /*
     功能：纯函数计算多人同胡（一炮多响）或单人胡牌时，按理论应收占比严格守恒分摊实扣总额（余数归离放炮者逆时针最近胡牌者）。
     */
    fun computeWinnerRewards(
        loserSeat: Int,
        winnerSeat2PlannedMap: Map<Int, Long>,
        totalActualDeducted: Long,
    ): Map<Int, Long> {
        val seat2RewardMap = LinkedHashMap<Int, Long>(winnerSeat2PlannedMap.size)
        if (winnerSeat2PlannedMap.isEmpty()) {
            return seat2RewardMap
        }
        val totalPlanned = winnerSeat2PlannedMap.values.sum()
        if (totalPlanned <= 0L || totalActualDeducted <= 0L) {
            for (winnerSeat in winnerSeat2PlannedMap.keys) {
                seat2RewardMap[winnerSeat] = 0L
            }
            return seat2RewardMap
        }

        if (winnerSeat2PlannedMap.size == 1) {
            val soleWinnerSeat = winnerSeat2PlannedMap.keys.first()
            seat2RewardMap[soleWinnerSeat] = totalActualDeducted
            return seat2RewardMap
        }

        val orderedWinners = winnerSeat2PlannedMap.keys.sortedBy { seat ->
            (seat - loserSeat + 4) % 4
        }
        val totalActualBig = BigInteger.valueOf(totalActualDeducted)
        val totalPlannedBig = BigInteger.valueOf(totalPlanned)
        var distributedSum = 0L
        for (winnerSeat in orderedWinners) {
            val plannedAmount = winnerSeat2PlannedMap.getValue(winnerSeat).coerceAtLeast(0L)
            val share = totalActualBig
                .multiply(BigInteger.valueOf(plannedAmount))
                .divide(totalPlannedBig)
                .toLong()
            seat2RewardMap[winnerSeat] = share
            distributedSum += share
        }
        val remainder = totalActualDeducted - distributedSum
        if (remainder > 0L) {
            val priorityWinnerSeat = orderedWinners.first()
            seat2RewardMap[priorityWinnerSeat] = (seat2RewardMap[priorityWinnerSeat] ?: 0L) + remainder
        }
        return seat2RewardMap
    }

    private suspend fun settleAndArchiveFinishedRoom(
        state: MjRoomActorState,
        endType: MjEndType,
        loserSeat: Int,
        winningTile: Int,
        winnerSeat2EvalMap: Map<Int, MjHuEvalResult>,
        endedAt: kotlin.time.Instant,
    ) {
        val orderedPlayers = state.orderedPlayers()
        // 1. 立即通知 Center 清理麻将房间路由
        Cluster.postCenter { stub ->
            stub.mjRoomFinished(
                CenterMjRoomFinishedAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .addAllPlayerIds(orderedPlayers.map { it.playerId })
                    .build(),
            )
        }

        val endedAtMillis = endedAt.toEpochMilliseconds()
        val seat2SettleDetailMap = LinkedHashMap<Int, MjSettleDetail>(4)

        if (endType == MjEndType.MjEndDraw || winnerSeat2EvalMap.isEmpty()) {
            // 荒庄流局：4 家均按平局（outcome=3）不扣豆不改积分，仍触发结算记录对局数与任务
            for (player in orderedPlayers) {
                val detail = settleSinglePlayer(
                    state = state,
                    player = player,
                    endedAtMillis = endedAtMillis,
                    outcome = 3,
                    isWinner = false,
                    zimoWin = false,
                    dianpaoWin = false,
                    isDianpaoLoser = false,
                    plannedBeansDelta = 0L,
                    scoreDelta = 0,
                    evalResult = null,
                )
                seat2SettleDetailMap[player.seat] = detail
            }
        } else if (endType == MjEndType.MjEndZiMo) {
            // 自摸：1 赢 3 输
            val winnerSeat = winnerSeat2EvalMap.keys.first()
            val winnerEval = winnerSeat2EvalMap.getValue(winnerSeat)
            val perLoserPlanned = state.baseScore * winnerEval.finalMultiplier.toLong()
            var totalActualDeducted = 0L

            for (player in orderedPlayers) {
                if (player.seat == winnerSeat) {
                    continue
                }
                val detail = settleSinglePlayer(
                    state = state,
                    player = player,
                    endedAtMillis = endedAtMillis,
                    outcome = 2,
                    isWinner = false,
                    zimoWin = false,
                    dianpaoWin = false,
                    isDianpaoLoser = false,
                    plannedBeansDelta = -perLoserPlanned,
                    scoreDelta = state.scoreLoseDelta,
                    evalResult = null,
                )
                totalActualDeducted += (-detail.beansDelta).coerceAtLeast(0L)
                seat2SettleDetailMap[player.seat] = detail
            }

            val winnerPlayer = state.getPlayerBySeat(winnerSeat)
            if (winnerPlayer != null) {
                seat2SettleDetailMap[winnerSeat] = settleSinglePlayer(
                    state = state,
                    player = winnerPlayer,
                    endedAtMillis = endedAtMillis,
                    outcome = 1,
                    isWinner = true,
                    zimoWin = true,
                    dianpaoWin = false,
                    isDianpaoLoser = false,
                    plannedBeansDelta = totalActualDeducted,
                    scoreDelta = state.scoreWinDelta,
                    evalResult = winnerEval,
                )
            }
        } else {
            // 点炮单响 / 一炮多响 / 抢杠胡：放炮者独付，其余未胡闲家平局
            val winnerSeat2PlannedMap = LinkedHashMap<Int, Long>(winnerSeat2EvalMap.size)
            for ((winnerSeat, evalResult) in winnerSeat2EvalMap) {
                winnerSeat2PlannedMap[winnerSeat] = state.baseScore * evalResult.finalMultiplier.toLong()
            }
            val totalPlannedDeduct = winnerSeat2PlannedMap.values.sum()
            var totalActualDeducted = 0L

            val loserPlayer = state.getPlayerBySeat(loserSeat)
            if (loserPlayer != null) {
                val loserDetail = settleSinglePlayer(
                    state = state,
                    player = loserPlayer,
                    endedAtMillis = endedAtMillis,
                    outcome = 2,
                    isWinner = false,
                    zimoWin = false,
                    dianpaoWin = false,
                    isDianpaoLoser = true,
                    plannedBeansDelta = -totalPlannedDeduct,
                    scoreDelta = state.scoreLoseDelta,
                    evalResult = null,
                )
                totalActualDeducted = (-loserDetail.beansDelta).coerceAtLeast(0L)
                seat2SettleDetailMap[loserSeat] = loserDetail
            }

            val winnerSeat2RewardMap = computeWinnerRewards(
                loserSeat = loserSeat,
                winnerSeat2PlannedMap = winnerSeat2PlannedMap,
                totalActualDeducted = totalActualDeducted,
            )

            for (player in orderedPlayers) {
                if (player.seat == loserSeat) {
                    continue
                }
                val winnerEval = winnerSeat2EvalMap[player.seat]
                if (winnerEval != null) {
                    val actualGain = winnerSeat2RewardMap[player.seat] ?: 0L
                    seat2SettleDetailMap[player.seat] = settleSinglePlayer(
                        state = state,
                        player = player,
                        endedAtMillis = endedAtMillis,
                        outcome = 1,
                        isWinner = true,
                        zimoWin = false,
                        dianpaoWin = true,
                        isDianpaoLoser = false,
                        plannedBeansDelta = actualGain,
                        scoreDelta = state.scoreWinDelta,
                        evalResult = winnerEval,
                    )
                } else {
                    seat2SettleDetailMap[player.seat] = settleSinglePlayer(
                        state = state,
                        player = player,
                        endedAtMillis = endedAtMillis,
                        outcome = 3,
                        isWinner = false,
                        zimoWin = false,
                        dianpaoWin = false,
                        isDianpaoLoser = false,
                        plannedBeansDelta = 0L,
                        scoreDelta = 0,
                        evalResult = null,
                    )
                }
            }
        }

        val orderedDetails = orderedPlayers.mapNotNull { seat2SettleDetailMap[it.seat] }
        val maxMultInGame = orderedDetails.maxOfOrNull { it.finalMultiplier } ?: 0

        // 2. 归档 DbMjReplay（带重试）
        val finishedReplay = DbMjReplay(
            _id = state.replayId,
            tierId = state.tierId,
            tierName = state.tierName,
            baseScore = state.baseScore,
            endedAt = endedAt,
            dealerSeat = state.dealerSeat,
            endType = endType.number,
            maxMultiplier = maxMultInGame,
            initialWallCount = state.initialWallCount,
            players = orderedDetails.map { detail ->
                MjReplayParticipant(
                    seat = detail.seat,
                    playerId = detail.playerId,
                    nickname = detail.nickname,
                    isWinner = detail.isWinner,
                    outcome = detail.outcome,
                    totalFan = detail.totalFan,
                    finalMultiplier = detail.finalMultiplier,
                    beansDelta = detail.beansDelta,
                    scoreDelta = detail.scoreDelta,
                )
            },
            initialHands = orderedPlayers.map { player ->
                MjReplayInitialHand(seat = player.seat, cards = player.initialHandCards)
            },
            actions = state.replayActions.toList(),
        )
        archiveWithRetry(finishedReplay)

        // 3. 向全桌在线玩家广播终局 4 家摊牌与明细
        val gameOverPush = MjGameOverPush.newBuilder()
            .setRoomId(state.roomId)
            .setTierId(state.tierId)
            .setTierName(state.tierName)
            .setDealerSeat(state.dealerSeat)
            .setEndType(endType)
            .setLoserSeat(loserSeat)
            .setWinningTile(winningTile)
            .setBaseScore(state.baseScore)
            .setWallRemainCount(state.wallRemainCount)
            .addAllDetails(orderedDetails)
            .build()
        broadcastToOnlinePlayers(state, gameOverPush)

        logger.info {
            "麻将终局结算完成: roomId=${state.roomId}, replayId=${state.replayId}, " +
                "endType=$endType, loserSeat=$loserSeat, winners=${winnerSeat2EvalMap.keys}, maxMult=$maxMultInGame"
        }
    }

    private suspend fun settleSinglePlayer(
        state: MjRoomActorState,
        player: MjRoomPlayerState,
        endedAtMillis: Long,
        outcome: Int,
        isWinner: Boolean,
        zimoWin: Boolean,
        dianpaoWin: Boolean,
        isDianpaoLoser: Boolean,
        plannedBeansDelta: Long,
        scoreDelta: Int,
        evalResult: MjHuEvalResult?,
    ): MjSettleDetail {
        val totalFan = evalResult?.totalFan ?: 0
        val finalMultiplier = evalResult?.finalMultiplier ?: 0
        val settleResp = Cluster.callGame(player.gameNodeId) { stub ->
            stub.notifyMjGameSettle(
                GameMjSettleAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(state.roomId)
                    .setReplayId(state.replayId)
                    .setEndedAtMillis(endedAtMillis)
                    .setTierId(state.tierId)
                    .setOutcome(outcome)
                    .setZimoWin(zimoWin)
                    .setDianpaoWin(dianpaoWin)
                    .setIsDianpaoLoser(isDianpaoLoser)
                    .setPlannedBeansDelta(plannedBeansDelta)
                    .setScoreDelta(scoreDelta)
                    .setTotalFan(totalFan)
                    .setFinalMultiplier(finalMultiplier)
                    .build(),
            )
        }
        val actualDelta: Long
        val newBeans: Long
        val newScore: Int
        val bankrupt: Boolean
        if (settleResp != null && settleResp.ok) {
            actualDelta = settleResp.actualBeansDelta
            newBeans = settleResp.newBeans
            newScore = settleResp.newScore
            bankrupt = settleResp.bankrupt
        } else if (plannedBeansDelta < 0L) {
            val plannedDeduct = -plannedBeansDelta
            val fallbackDeduct = minOf(player.brief.beans.coerceAtLeast(0L), plannedDeduct)
            actualDelta = -fallbackDeduct
            newBeans = (player.brief.beans - fallbackDeduct).coerceAtLeast(0L)
            newScore = (player.brief.score + scoreDelta).coerceAtLeast(0)
            bankrupt = fallbackDeduct < plannedDeduct
        } else {
            actualDelta = plannedBeansDelta
            newBeans = (player.brief.beans + plannedBeansDelta).coerceAtLeast(0L)
            newScore = (player.brief.score + scoreDelta).coerceAtLeast(0)
            bankrupt = false
        }

        val builder = MjSettleDetail.newBuilder()
            .setSeat(player.seat)
            .setPlayerId(player.playerId)
            .setNickname(player.brief.nickname)
            .setIsDealer(player.isDealer)
            .setIsWinner(isWinner)
            .setOutcome(outcome)
            .addAllRemainCards(player.handCards)
            .addAllMelds(player.melds.map { it.toProto(revealAnGang = true) })
            .setTotalFan(totalFan)
            .setFinalMultiplier(finalMultiplier)
            .setBeansDelta(actualDelta)
            .setNewBeans(newBeans)
            .setBankrupt(bankrupt)
            .setScoreDelta(scoreDelta)
            .setNewScore(newScore)
        if (evalResult != null) {
            builder.addAllFans(evalResult.fans)
        }
        return builder.build()
    }

    private suspend fun archiveWithRetry(finishedReplay: DbMjReplay) {
        for (attempt in 1..3) {
            try {
                mjReplayArchiveService.archiveFinishedGame(finishedReplay)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                logger.error(failure) { "麻将回放归档失败: replayId=${finishedReplay._id}, attempt=$attempt" }
                if (attempt < 3) {
                    delay(250L * attempt)
                }
            }
        }
    }
}
