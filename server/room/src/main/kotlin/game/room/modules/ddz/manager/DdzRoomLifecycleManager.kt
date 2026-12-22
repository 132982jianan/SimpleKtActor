package game.room.modules.ddz.manager

import game.room.modules.ddz.actor.DdzRoomActor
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
import game.room.modules.ddz.actor.DdzRoomActorId
import game.room.modules.ddz.actor.DdzRoomActorState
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
        ddzRoomActor: DdzRoomActor,
        ddzRoomCreateAsk: DdzRoomCreateAsk,
    ): DdzRoomCreateAnswer {
        // 1. 校验参战人数与场次配置合法性，不合法时直接关闭房间 Actor
        if (ddzRoomCreateAsk.playersList.size != 3) {
            ddzRoomActor.close()
            return DdzRoomCreateAnswer.newBuilder().setOk(false).setMessage("斗地主房间必须恰好包含 3 名玩家").build()
        }
        val tierConfig = DdzConfigModule.getTierById(ddzRoomCreateAsk.tierId)
        if (tierConfig == null) {
            ddzRoomActor.close()
            return DdzRoomCreateAnswer.newBuilder().setOk(false).setMessage("未知斗地主场次: ${ddzRoomCreateAsk.tierId}").build()
        }

        // 2. 初始化房间状态与三名玩家的座位映射表
        val state = DdzRoomActorState(
            roomId = ddzRoomActor.actorId.roomId,
            replayId = idService.newDdzReplayId(),
            tierId = tierConfig.tierId,
            tierName = tierConfig.name,
            baseScore = tierConfig.baseScore,
            maxMultiplier = tierConfig.maxMultiplier,
            scoreWinDelta = tierConfig.scoreWinDelta,
            scoreLoseDelta = tierConfig.scoreLoseDelta,
        )
        for (initPlayer in ddzRoomCreateAsk.playersList) {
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
        ddzRoomActor.state = state

        // 3. 随机选定首叫座位并执行首轮发牌与快照广播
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
        // 1. 生成洗好的 54 张牌（支持测试覆盖牌堆），分配底牌与三家各 17 张初始手牌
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

        // 2. 重置回合状态至叫分阶段并指定首叫座位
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

        // 3. 开启当前回合倒计时并向所有在线玩家私发防透视快照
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
        ddzRoomActor: DdzRoomActor,
        ddzRoomPlayerReconnectAsk: DdzRoomPlayerReconnectAsk,
    ): DdzRoomPlayerReconnectAnswer {
        // 1. 校验房间状态并定位重连玩家，刷新 Game 节点与在线状态
        if (!ddzRoomActor.hasState() || ddzRoomActor.state.finished) {
            return DdzRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.DdzRoomNotFound).build()
        }
        val state = ddzRoomActor.state
        val player = state.getPlayerById(ddzRoomPlayerReconnectAsk.playerId)
            ?: return DdzRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.DdzRoomNotFound).build()

        player.gameNodeId = NodeId(ddzRoomPlayerReconnectAsk.newGameNodeId)
        player.brief = ddzRoomPlayerReconnectAsk.latestBrief
        player.online = true

        // 2. 重连自动解除托管并在轮到该玩家时重新按人工超时排期
        if (player.trustee) {
            ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = false)
            if (state.turnState.currentTurnSeat == player.seat) {
                ddzRoomTimerManager.scheduleCurrentTurn(state)
            }
        }

        // 3. 通知其余在线玩家该座位恢复在线，并向重连玩家私发防透视快照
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
        logger.info { "斗地主玩家重连成功: roomId=${state.roomId}, playerId=${ddzRoomPlayerReconnectAsk.playerId}, newGame=${ddzRoomPlayerReconnectAsk.newGameNodeId}" }
        return DdzRoomPlayerReconnectAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理玩家断线离线：标记离线、通知他家并立即开启托管代打。
     */
    fun handleOffline(
        ddzRoomActor: DdzRoomActor,
        ddzRoomPlayerOfflineAsk: DdzRoomPlayerOfflineAsk,
    ): DdzRoomPlayerOfflineAnswer {
        // 1. 校验房间状态并定位离线玩家，标记其离线状态
        if (!ddzRoomActor.hasState() || ddzRoomActor.state.finished) {
            return DdzRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.DdzRoomNotFound).build()
        }
        val state = ddzRoomActor.state
        val player = state.getPlayerById(ddzRoomPlayerOfflineAsk.playerId)
            ?: return DdzRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.DdzRoomNotFound).build()

        player.online = false
        // 2. 向同桌其他在线玩家广播离线状态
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

        // 3. 立即为离线玩家开启自动托管代打
        ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = true)
        logger.info { "斗地主玩家离线并切入托管: roomId=${state.roomId}, playerId=${ddzRoomPlayerOfflineAsk.playerId}" }
        return DdzRoomPlayerOfflineAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理斗地主房间内聊天消息发送并广播给三家在线玩家。
     */
    fun handleRoomChatSend(
        state: DdzRoomActorState,
        playerId: Long,
        chatSendReq: ChatSendReq,
    ): ChatSendResp {
        // 1. 校验发言玩家归属与聊天内容非空及长度限制
        val player = state.getPlayerById(playerId)
            ?: return ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build()

        val content = chatSendReq.content.trim()
        if (content.isEmpty()) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatEmptyContent).build()
        }
        if (content.length > ChatConfigModule.chatMaxContentLen) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatTooLong).build()
        }

        // 2. 组装聊天消息并追加至定长最近聊天队列
        val chatMessage = ChatMessage.newBuilder()
            .setMsgUid(idService.newChatId())
            .setChannel(ChatChannel.ChatRoom)
            .setSenderId(playerId)
            .setSenderName(player.brief.nickname)
            .setTargetId(state.roomId)
            .setContent(content)
            .setTimestamp(GameClock.nowMillis())
            .build()

        state.recentChats.addLast(chatMessage)
        while (state.recentChats.size > ChatConfigModule.chatHistoryLimit) {
            state.recentChats.removeFirst()
        }

        // 3. 向全桌在线玩家广播消息并返回成功
        val push = ChatMessagePush.newBuilder().setMessage(chatMessage).build()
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
        ddzRoomActor: DdzRoomActor,
        winnerSeat: Int,
        springType: DdzSpringType,
    ) {
        // 1. 幂等标记对局结束、取消回合计时器并记录终局时间
        val state = ddzRoomActor.state
        if (state.finished) {
            return
        }
        state.finished = true
        state.cancelTurnTimer()
        val endedAt = GameClock.now()

        // 2. 注册 onClose 结算归档钩子并触发关闭房间 Actor
        ddzRoomActor.onClose {
            settleAndArchiveFinishedRoom(state, winnerSeat, springType, endedAt)
        }
        ddzRoomActor.close()
    }

    /*
     功能：为指定接收玩家构建防透视全量房间快照（仅包含本人手牌，叫分期底牌置空）。
     */
    fun buildSnapshotForPlayer(state: DdzRoomActorState, targetPlayer: DdzRoomPlayerState): DdzRoomSnapshotPush {
        // 1. 填充房间基础配置、个人私密手牌、三家座位状态与最近聊天记录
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

        // 2. 按阶段与桌面状态补充公开底牌与当前待压牌型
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
        // 1. 判断胜方阵营：地主获胜则独得全部实扣豆子
        val seat2RewardMap = LinkedHashMap<Int, Long>()
        val landlordWon = winnerSeat == landlordSeat
        if (landlordWon) {
            seat2RewardMap[landlordSeat] = totalActualDeducted
        } else {
            // 2. 农民获胜则两农民均分实扣总额，奇数余豆归先走完的获胜农民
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
            val settleAnswer = Cluster.callGame(loser.gameNodeId) { stub ->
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
            if (settleAnswer != null && settleAnswer.ok) {
                actualDelta = settleAnswer.actualBeansDelta
                newBeans = settleAnswer.newBeans
                newScore = settleAnswer.newScore
                bankrupt = settleAnswer.bankrupt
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
            val settleAnswer = Cluster.callGame(winner.gameNodeId) { stub ->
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
            val newBeans = if (settleAnswer != null && settleAnswer.ok) {
                settleAnswer.newBeans
            } else {
                winner.brief.beans + actualGain
            }
            val newScore = if (settleAnswer != null && settleAnswer.ok) {
                settleAnswer.newScore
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
        // 1. 最多尝试 3 次调用归档服务写入终局回放
        for (attempt in 1..3) {
            try {
                ddzReplayArchiveService.archiveFinishedGame(finishedReplay)
                return
            } catch (cancellationException: CancellationException) {
                throw cancellationException
            } catch (exception: Exception) {
                // 2. 记录异常日志并在未达重试上限前按线性退避延迟重试
                logger.error(exception) { "斗地主回放归档失败: replayId=${finishedReplay._id}, attempt=$attempt" }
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
