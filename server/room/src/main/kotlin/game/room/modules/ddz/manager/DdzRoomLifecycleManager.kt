package game.room.modules.ddz.manager

import com.google.protobuf.Message
import game.common.actor.Actor
import game.common.db.DbDdzReplay
import game.common.db.model.DdzReplayInitialHand
import game.common.db.model.DdzReplayParticipant
import game.common.modules.chat.config.ChatConfigModule
import game.common.modules.ddz.DdzReplayArchiveService
import game.common.modules.ddz.config.DdzConfigModule
import game.common.modules.id.IdService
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
import game.proto.DdzGameOverPush
import game.proto.DdzPhase
import game.proto.DdzPlayerStatusPush
import game.proto.DdzRoomSnapshotPush
import game.proto.DdzSettleDetail
import game.proto.DdzSpringType
import game.proto.ErrorCode
import game.room.modules.ddz.model.DdzRoomActorId
import game.room.modules.ddz.model.DdzRoomActorState
import game.room.modules.ddz.model.DdzRoomPlayerState
import game.rpc.proto.CenterDdzRoomFinishedAsk
import game.rpc.proto.DdzRoomCreateAnswer
import game.rpc.proto.DdzRoomCreateAsk
import game.rpc.proto.DdzRoomPlayerOfflineAnswer
import game.rpc.proto.DdzRoomPlayerOfflineAsk
import game.rpc.proto.DdzRoomPlayerReconnectAnswer
import game.rpc.proto.DdzRoomPlayerReconnectAsk
import game.rpc.proto.GameDdzSettleAsk
import game.rpc.proto.GamePushPlayerAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/*
 功能：斗地主建房、洗牌发牌、防透视私有快照、重连/离线、房间聊天、回放归档与两阶段豆子守恒结算管理器。
 */
object DdzRoomLifecycleManager : IService {
    private val logger = KotlinLogging.logger {}

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val ddzReplayArchiveService: DdzReplayArchiveService
        get() = SingletonFactory.getInst(DdzReplayArchiveService::class.java)

    private val ddzCardRuleManager: DdzCardRuleManager
        get() = SingletonFactory.getInst(DdzCardRuleManager::class.java)

    private val ddzRoomTimerManager: DdzRoomTimerManager
        get() = SingletonFactory.getInst(DdzRoomTimerManager::class.java)

    /*
     功能：初始化三人斗地主纯内存房间、发牌并向三家分别推送防透视初始快照。
     */
    suspend fun handleCreate(
        actor: Actor<DdzRoomActorId, DdzRoomActorState>,
        req: DdzRoomCreateAsk,
    ): DdzRoomCreateAnswer {
        if (req.playersList.size != 3) {
            actor.close()
            return DdzRoomCreateAnswer.newBuilder().setOk(false).setMessage("斗地主房间必须恰好包含 3 名玩家").build()
        }
        val tierConfig = DdzConfigModule.getTierById(req.tierId)
        if (tierConfig == null) {
            actor.close()
            return DdzRoomCreateAnswer.newBuilder().setOk(false).setMessage("未知斗地主场次: ${req.tierId}").build()
        }

        val state = DdzRoomActorState(
            roomId = actor.actorId.roomId,
            replayId = idService.newDdzReplayId(),
            tierId = tierConfig.tierId,
            tierName = tierConfig.name,
            baseScore = tierConfig.baseScore,
            maxMultiplier = tierConfig.maxMultiplier,
            scoreWinDelta = tierConfig.scoreWinDelta,
            scoreLoseDelta = tierConfig.scoreLoseDelta,
        )
        for (initPlayer in req.playersList) {
            val playerState = DdzRoomPlayerState(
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

        val firstBidSeat = Random.nextInt(3)
        dealNewRound(state, firstBidSeat = firstBidSeat)
        logger.info {
            "DdzRoomActor 创建完成: roomId=${state.roomId}, tierId=${state.tierId}, players=${state.playerId2SeatMap.keys}"
        }
        return DdzRoomCreateAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：洗 54 张牌发 17×3 + 3 张底牌，重置本轮叫分状态，开启倒计时并按玩家私发防透视快照。
     */
    fun dealNewRound(state: DdzRoomActorState, firstBidSeat: Int, deckOverride: List<Int>? = null) {
        val deck = if (deckOverride != null && deckOverride.size == DdzCardRuleManager.TOTAL_CARDS) {
            deckOverride
        } else {
            (0 until DdzCardRuleManager.TOTAL_CARDS).shuffled(Random)
        }

        state.replayActions.clear()
        state.bottomCards.clear()
        state.bottomCards.addAll(ddzCardRuleManager.sortCardsDescending(deck.subList(51, 54)))

        for (seat in 0..2) {
            val player = state.getPlayerBySeat(seat) ?: continue
            val dealt = ddzCardRuleManager.sortCardsDescending(deck.subList(seat * 17, (seat + 1) * 17))
            player.resetForNewDeal(dealt)
        }

        val turnState = state.turnState
        turnState.phase = DdzPhase.DdzPhaseBidding
        turnState.firstBidSeat = firstBidSeat
        turnState.currentTurnSeat = firstBidSeat
        turnState.bidTurnsCompleted = 0
        turnState.highestBid = 0
        turnState.highestBidSeat = -1
        turnState.landlordSeat = -1
        turnState.multiplier = 1
        turnState.bombCount = 0
        turnState.lastPlaySeat = -1
        turnState.lastPattern = null
        turnState.passCount = 0

        ddzRoomTimerManager.scheduleCurrentTurn(state)

        for (player in state.orderedPlayers()) {
            if (player.online) {
                postGamePushToPlayer(player, buildSnapshotForPlayer(state, player))
            }
        }
    }

    /*
     功能：处理玩家断线重连进入斗地主房间：更新最新 Game 节点、自动取消托管、通知他家在线并私发防透视全量快照。
     */
    fun handleReconnect(
        actor: Actor<DdzRoomActorId, DdzRoomActorState>,
        req: DdzRoomPlayerReconnectAsk,
    ): DdzRoomPlayerReconnectAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return DdzRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.DdzRoomNotFound).build()
        }
        val state = actor.state
        val player = state.getPlayerById(req.playerId)
            ?: return DdzRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.DdzRoomNotFound).build()

        player.gameNodeId = NodeId(req.newGameNodeId)
        player.brief = req.latestBrief
        player.online = true

        // 重连自动解除托管，恢复人工操作权
        if (player.trustee) {
            ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = false)
            if (state.turnState.currentTurnSeat == player.seat) {
                ddzRoomTimerManager.scheduleCurrentTurn(state)
            }
        }

        val statusPush = DdzPlayerStatusPush.newBuilder()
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
        logger.info { "斗地主玩家重连成功: roomId=${state.roomId}, playerId=${req.playerId}, newGame=${req.newGameNodeId}" }
        return DdzRoomPlayerReconnectAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理玩家断线离线：标记离线、通知他家并立即开启托管代打。
     */
    fun handleOffline(
        actor: Actor<DdzRoomActorId, DdzRoomActorState>,
        req: DdzRoomPlayerOfflineAsk,
    ): DdzRoomPlayerOfflineAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return DdzRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.DdzRoomNotFound).build()
        }
        val state = actor.state
        val player = state.getPlayerById(req.playerId)
            ?: return DdzRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.DdzRoomNotFound).build()

        player.online = false
        val statusPush = DdzPlayerStatusPush.newBuilder()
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

        ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = true)
        logger.info { "斗地主玩家离线并切入托管: roomId=${state.roomId}, playerId=${req.playerId}" }
        return DdzRoomPlayerOfflineAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理斗地主房间内聊天消息发送并广播给三家在线玩家。
     */
    fun handleRoomChatSend(
        state: DdzRoomActorState,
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
     功能：读取斗地主房间最近聊天历史。
     */
    fun handleRoomChatHistory(state: DdzRoomActorState): ChatHistoryResp {
        return ChatHistoryResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setChannel(ChatChannel.ChatRoom)
            .setTargetId(state.roomId)
            .addAllMessages(state.recentChats)
            .build()
    }

    /*
     功能：结束斗地主牌局，注册 onClose 异步执行两阶段豆子守恒结算、归档 DbDdzReplay 与终局广播，随后关闭 Actor。
     */
    fun finishGame(
        actor: Actor<DdzRoomActorId, DdzRoomActorState>,
        winnerSeat: Int,
        springType: DdzSpringType,
    ) {
        val state = actor.state
        if (state.finished) {
            return
        }
        state.finished = true
        state.cancelTurnTimer()
        val endedAt = GameClock.now()

        actor.onClose {
            settleAndArchiveFinishedRoom(state, winnerSeat, springType, endedAt)
        }
        actor.close()
    }

    /*
     功能：为指定接收玩家构建防透视全量房间快照（仅包含本人手牌，叫分期底牌置空）。
     */
    fun buildSnapshotForPlayer(state: DdzRoomActorState, targetPlayer: DdzRoomPlayerState): DdzRoomSnapshotPush {
        val turnState = state.turnState
        val builder = DdzRoomSnapshotPush.newBuilder()
            .setRoomId(state.roomId)
            .setTierId(state.tierId)
            .setTierName(state.tierName)
            .setBaseScore(state.baseScore)
            .setMaxMultiplier(state.maxMultiplier)
            .setPhase(turnState.phase)
            .setRedealCount(turnState.redealCount)
            .setMySeat(targetPlayer.seat)
            .addAllMyCards(targetPlayer.handCards)
            .addAllSeats(state.orderedPlayers().map { it.toSeatInfoProto() })
            .setLandlordSeat(turnState.landlordSeat)
            .setHighestBid(turnState.highestBid)
            .setMultiplier(turnState.multiplier)
            .setBombCount(turnState.bombCount)
            .setCurrentTurnSeat(turnState.currentTurnSeat)
            .setTurnRemainMs(turnState.remainingTurnMillis())
            .setLastPlaySeat(turnState.lastPlaySeat)
            .addAllSeatLastActions(state.orderedPlayers().map { it.toSeatLastActionProto() })
            .addAllRecentChats(state.recentChats)

        if (turnState.phase != DdzPhase.DdzPhaseBidding && turnState.landlordSeat >= 0) {
            builder.addAllBottomCards(state.bottomCards)
        }
        val lastPattern = turnState.lastPattern
        if (lastPattern != null && turnState.lastPlaySeat >= 0) {
            builder.setLastPlay(lastPattern.toProto())
        }
        return builder.build()
    }

    /*
     功能：向全桌在线玩家异步推送指定下行消息。
     */
    fun broadcastToOnlinePlayers(state: DdzRoomActorState, message: Message) {
        for (player in state.orderedPlayers()) {
            if (player.online) {
                postGamePushToPlayer(player, message)
            }
        }
    }

    /*
     功能：纯函数计算两阶段防负豆豆子守恒结算结果（供线上结算与单元测试共用）。
     */
    fun computeTwoPhaseRewards(
        landlordSeat: Int,
        winnerSeat: Int,
        totalActualDeducted: Long,
        seats: List<Int>,
    ): Map<Int, Long> {
        val seat2RewardMap = LinkedHashMap<Int, Long>()
        val landlordWon = winnerSeat == landlordSeat
        if (landlordWon) {
            seat2RewardMap[landlordSeat] = totalActualDeducted
        } else {
            val farmerSeats = seats.filter { it != landlordSeat }
            val baseShare = totalActualDeducted / 2L
            val remainder = totalActualDeducted - baseShare * 2L
            for (farmerSeat in farmerSeats) {
                seat2RewardMap[farmerSeat] = if (farmerSeat == winnerSeat) {
                    baseShare + remainder
                } else {
                    baseShare
                }
            }
        }
        return seat2RewardMap
    }

    private suspend fun settleAndArchiveFinishedRoom(
        state: DdzRoomActorState,
        winnerSeat: Int,
        springType: DdzSpringType,
        endedAt: kotlin.time.Instant,
    ) {
        val orderedPlayers = state.orderedPlayers()
        // 1. 立即通知 Center 清理斗地主房间路由
        Cluster.postCenter { stub ->
            stub.ddzRoomFinished(
                CenterDdzRoomFinishedAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .addAllPlayerIds(orderedPlayers.map { it.playerId })
                    .build(),
            )
        }

        val turnState = state.turnState
        val landlordSeat = turnState.landlordSeat
        val landlordWon = winnerSeat == landlordSeat
        val finalMultiplier = turnState.multiplier
        val unitBeans = state.baseScore * finalMultiplier.toLong()
        val springTriggered = springType != DdzSpringType.DdzSpringNone
        val endedAtMillis = endedAt.toEpochMilliseconds()

        val losers = orderedPlayers.filter { player ->
            if (landlordWon) {
                player.seat != landlordSeat
            } else {
                player.seat == landlordSeat
            }
        }
        val winners = orderedPlayers.filter { player ->
            if (landlordWon) {
                player.seat == landlordSeat
            } else {
                player.seat != landlordSeat
            }
        }

        val seat2SettleDetailMap = LinkedHashMap<Int, DdzSettleDetail>()
        var totalActualDeducted = 0L

        // 2. 阶段一：先向输家所在 Game 节点发起实扣，汇总实际扣除总额（防负豆保护）
        for (loser in losers) {
            val plannedDeduct = if (loser.seat == landlordSeat) {
                unitBeans * 2L
            } else {
                unitBeans
            }
            val settleResp = Cluster.callGame(loser.gameNodeId) { stub ->
                stub.notifyDdzGameSettle(
                    GameDdzSettleAsk.newBuilder()
                        .setPlayerId(loser.playerId)
                        .setRoomId(state.roomId)
                        .setReplayId(state.replayId)
                        .setEndedAtMillis(endedAtMillis)
                        .setTierId(state.tierId)
                        .setIsLandlord(loser.isLandlord)
                        .setWon(false)
                        .setPlannedBeansDelta(-plannedDeduct)
                        .setScoreDelta(state.scoreLoseDelta)
                        .setSpringTriggered(springTriggered)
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
            } else {
                val fallbackDeduct = minOf(loser.brief.beans.coerceAtLeast(0L), plannedDeduct)
                actualDelta = -fallbackDeduct
                newBeans = (loser.brief.beans - fallbackDeduct).coerceAtLeast(0L)
                newScore = (loser.brief.score + state.scoreLoseDelta).coerceAtLeast(0)
                bankrupt = fallbackDeduct < plannedDeduct
            }
            totalActualDeducted += (-actualDelta).coerceAtLeast(0L)
            seat2SettleDetailMap[loser.seat] = DdzSettleDetail.newBuilder()
                .setSeat(loser.seat)
                .setPlayerId(loser.playerId)
                .setNickname(loser.brief.nickname)
                .setIsLandlord(loser.isLandlord)
                .addAllRemainCards(loser.handCards)
                .setBeansDelta(actualDelta)
                .setNewBeans(newBeans)
                .setBankrupt(bankrupt)
                .setScoreDelta(state.scoreLoseDelta)
                .setNewScore(newScore)
                .build()
        }

        // 3. 阶段二：按实扣总额严格守恒分配给赢家
        val seat2RewardMap = computeTwoPhaseRewards(
            landlordSeat = landlordSeat,
            winnerSeat = winnerSeat,
            totalActualDeducted = totalActualDeducted,
            seats = orderedPlayers.map { it.seat },
        )
        for (winner in winners) {
            val actualGain = seat2RewardMap[winner.seat] ?: 0L
            val settleResp = Cluster.callGame(winner.gameNodeId) { stub ->
                stub.notifyDdzGameSettle(
                    GameDdzSettleAsk.newBuilder()
                        .setPlayerId(winner.playerId)
                        .setRoomId(state.roomId)
                        .setReplayId(state.replayId)
                        .setEndedAtMillis(endedAtMillis)
                        .setTierId(state.tierId)
                        .setIsLandlord(winner.isLandlord)
                        .setWon(true)
                        .setPlannedBeansDelta(actualGain)
                        .setScoreDelta(state.scoreWinDelta)
                        .setSpringTriggered(springTriggered)
                        .setFinalMultiplier(finalMultiplier)
                        .build(),
                )
            }
            val newBeans = if (settleResp != null && settleResp.ok) {
                settleResp.newBeans
            } else {
                winner.brief.beans + actualGain
            }
            val newScore = if (settleResp != null && settleResp.ok) {
                settleResp.newScore
            } else {
                winner.brief.score + state.scoreWinDelta
            }
            seat2SettleDetailMap[winner.seat] = DdzSettleDetail.newBuilder()
                .setSeat(winner.seat)
                .setPlayerId(winner.playerId)
                .setNickname(winner.brief.nickname)
                .setIsLandlord(winner.isLandlord)
                .addAllRemainCards(winner.handCards)
                .setBeansDelta(actualGain)
                .setNewBeans(newBeans)
                .setBankrupt(false)
                .setScoreDelta(state.scoreWinDelta)
                .setNewScore(newScore)
                .build()
        }

        val orderedDetails = orderedPlayers.mapNotNull { seat2SettleDetailMap[it.seat] }

        // 4. 归档 DbDdzReplay（带重试）
        val finishedReplay = DbDdzReplay(
            _id = state.replayId,
            tierId = state.tierId,
            tierName = state.tierName,
            baseScore = state.baseScore,
            endedAt = endedAt,
            landlordSeat = landlordSeat,
            landlordWon = landlordWon,
            finalMultiplier = finalMultiplier,
            springType = springType.number,
            firstBidSeat = turnState.firstBidSeat,
            players = orderedDetails.map { detail ->
                DdzReplayParticipant(
                    seat = detail.seat,
                    playerId = detail.playerId,
                    nickname = detail.nickname,
                    isLandlord = detail.isLandlord,
                    beansDelta = detail.beansDelta,
                    scoreDelta = detail.scoreDelta,
                )
            },
            initialHands = orderedPlayers.map { player ->
                DdzReplayInitialHand(seat = player.seat, cards = player.initialHandCards)
            },
            bottomCards = state.bottomCards.toList(),
            actions = state.replayActions.toList(),
        )
        archiveWithRetry(finishedReplay)

        // 5. 向全桌在线玩家广播终局摊牌与明细
        val gameOverPush = DdzGameOverPush.newBuilder()
            .setRoomId(state.roomId)
            .setTierId(state.tierId)
            .setTierName(state.tierName)
            .setLandlordSeat(landlordSeat)
            .setLandlordWon(landlordWon)
            .setBaseScore(state.baseScore)
            .setBidScore(turnState.highestBid)
            .setBombCount(turnState.bombCount)
            .setSpringType(springType)
            .setFinalMultiplier(finalMultiplier)
            .addAllDetails(orderedDetails)
            .build()
        broadcastToOnlinePlayers(state, gameOverPush)

        logger.info {
            "斗地主终局结算完成: roomId=${state.roomId}, replayId=${state.replayId}, " +
                "landlordSeat=$landlordSeat, landlordWon=$landlordWon, mult=$finalMultiplier, spring=$springType"
        }
    }

    private suspend fun archiveWithRetry(finishedReplay: DbDdzReplay) {
        for (attempt in 1..3) {
            try {
                ddzReplayArchiveService.archiveFinishedGame(finishedReplay)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                logger.error(failure) { "斗地主回放归档失败: replayId=${finishedReplay._id}, attempt=$attempt" }
                if (attempt < 3) {
                    delay(250L * attempt)
                }
            }
        }
    }

    private fun postGamePushToPlayer(player: DdzRoomPlayerState, message: Message) {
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
}
