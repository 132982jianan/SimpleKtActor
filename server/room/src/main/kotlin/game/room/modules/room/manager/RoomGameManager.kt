package game.room.modules.room.manager

import com.google.protobuf.Message
import game.common.db.DbReplay
import game.common.db.model.RecordedAction
import game.common.db.model.ReplayParticipant
import game.common.modules.replay.ReplayArchiveService
import game.proto.ReplayActionKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import game.common.actor.Actor
import game.common.modules.chat.config.ChatConfigModule
import game.common.modules.id.IdService
import game.common.modules.match.config.MatchConfigModule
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
import game.proto.GameOverReason
import game.proto.OpponentStatusPush
import game.proto.PieceColor
import game.proto.PlayerSettleDetail
import game.proto.RoomDrawOfferPush
import game.proto.RoomDrawOfferResp
import game.proto.RoomDrawRespondReq
import game.proto.RoomDrawRespondResp
import game.proto.RoomDrawResultPush
import game.proto.RoomGameOverPush
import game.proto.RoomMovePush
import game.proto.RoomMoveReq
import game.proto.RoomMoveResp
import game.proto.RoomResignResp
import game.proto.RoomSnapshotPush
import game.room.modules.room.model.RoomActorId
import game.room.modules.room.model.RoomActorState
import game.room.modules.room.model.RoomPlayerState
import game.rpc.proto.CenterRoomFinishedAsk
import game.rpc.proto.GamePushPlayerAsk
import game.rpc.proto.GameSettleAsk
import game.rpc.proto.RoomCreateAnswer
import game.rpc.proto.RoomCreateAsk
import game.rpc.proto.RoomPlayerOfflineAnswer
import game.rpc.proto.RoomPlayerOfflineAsk
import game.rpc.proto.RoomPlayerReconnectAnswer
import game.rpc.proto.RoomPlayerReconnectAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：五子棋对局规则、断线重连快照恢复、房间聊天与终局结算管理器。
 */
object RoomGameManager : IService {
    private val replayArchiveService: ReplayArchiveService
        get() = SingletonFactory.getInst(ReplayArchiveService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    /*
     功能：初始化新建对局房间并向双方下发首帧全量棋盘快照。
     */
    suspend fun handleCreate(
        actor: Actor<RoomActorId, RoomActorState>,
        req: RoomCreateAsk,
    ): RoomCreateAnswer {
        if (req.playersList.size != 2) {
            actor.close()
            return RoomCreateAnswer.newBuilder().setOk(false).setMessage("房间必须恰好包含 2 名玩家").build()
        }

        val state = RoomActorState(roomId = actor.actorId.roomId, replayId = idService.newReplayId())
        for (initPlayer in req.playersList) {
            val color = PieceColor.forNumber(initPlayer.color) ?: PieceColor.PieceBlack
            val roomPlayerState = RoomPlayerState(
                brief = initPlayer.brief,
                gameNodeId = NodeId(initPlayer.gameNodeId),
                color = color,
                online = true,
            )
            state.playerId2RoomPlayerStateMap[roomPlayerState.playerId] = roomPlayerState
        }
        actor.state = state

        val roomSnapshot = buildSnapshot(state)
        for (player in state.playerId2RoomPlayerStateMap.values) {
            postGamePushToPlayer(player, roomSnapshot)
        }
        logger.info { "RoomActor 创建完成: roomId=${state.roomId}, players=${state.playerId2RoomPlayerStateMap.keys}" }
        return RoomCreateAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：处理房间内玩家重连，刷新新 Game 节点并推送全量快照与对手在线状态。
     */
    fun handleReconnect(
        actor: Actor<RoomActorId, RoomActorState>,
        req: RoomPlayerReconnectAsk,
    ): RoomPlayerReconnectAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return RoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.RoomNotFound).build()
        }
        val state = actor.state
        val player = state.playerId2RoomPlayerStateMap[req.playerId]
            ?: return RoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.RoomNotFound).build()

        player.gameNodeId = NodeId(req.newGameNodeId)
        player.brief = req.latestBrief
        player.online = true

        val opponent = state.opponentOf(req.playerId)
        if (opponent != null && opponent.online) {
            postGamePushToPlayer(
                opponent,
                OpponentStatusPush.newBuilder()
                    .setRoomId(state.roomId)
                    .setPlayerId(req.playerId)
                    .setOnline(true)
                    .build(),
            )
        }

        postGamePushToPlayer(player, buildSnapshot(state))
        logger.info { "玩家重连恢复房间成功: roomId=${state.roomId}, playerId=${req.playerId}, newGame=${req.newGameNodeId}" }
        return RoomPlayerReconnectAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理房间内玩家离线（不判负、保留纯内存房间并通知对手状态）。
     */
    fun handleOffline(
        actor: Actor<RoomActorId, RoomActorState>,
        req: RoomPlayerOfflineAsk,
    ): RoomPlayerOfflineAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return RoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.RoomNotFound).build()
        }
        val state = actor.state
        val player = state.playerId2RoomPlayerStateMap[req.playerId]
            ?: return RoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.RoomNotFound).build()

        player.online = false
        val opponent = state.opponentOf(req.playerId)
        if (opponent != null && opponent.online) {
            postGamePushToPlayer(
                opponent,
                OpponentStatusPush.newBuilder()
                    .setRoomId(state.roomId)
                    .setPlayerId(req.playerId)
                    .setOnline(false)
                    .build(),
            )
        }
        logger.info { "房间内玩家离线（不判负、保留纯内存房间）: roomId=${state.roomId}, playerId=${req.playerId}" }
        return RoomPlayerOfflineAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验轮次和落子位置，更新棋盘并检查终局。
     */
    suspend fun handleRoomMove(
        actor: Actor<RoomActorId, RoomActorState>,
        playerId: Long,
        request: RoomMoveReq,
    ): RoomMoveResp {
        val state = actor.state
        if (state.finished) {
            return RoomMoveResp.newBuilder().setCode(ErrorCode.RoomAlreadyFinished).build()
        }
        val player = state.playerId2RoomPlayerStateMap[playerId]
            ?: return RoomMoveResp.newBuilder().setCode(ErrorCode.RoomNotFound).build()
        if (player.color != state.currentTurn) {
            return RoomMoveResp.newBuilder().setCode(ErrorCode.RoomNotYourTurn).build()
        }

        if (!state.board.isInBounds(request.x, request.y)) {
            return RoomMoveResp.newBuilder().setCode(ErrorCode.RoomOutOfBounds).build()
        }
        if (!state.board.isEmpty(request.x, request.y)) {
            return RoomMoveResp.newBuilder().setCode(ErrorCode.RoomCellOccupied).build()
        }

        val now = GameClock.nowMillis()
        val moveRecord = state.board.place(request.x, request.y, player.color, playerId, now)
        state.pendingDrawOfferBy = null

        state.replayActions.add(RecordedAction(ReplayActionKind.ReplayMove.number, player.color.number, request.x, request.y))

        val won = state.board.checkWinAt(request.x, request.y, player.color)
        val full = !won && state.board.isFull()
        val nextTurn = if (won || full) {
            PieceColor.PieceNone
        } else if (state.currentTurn == PieceColor.PieceBlack) {
            PieceColor.PieceWhite
        } else {
            PieceColor.PieceBlack
        }
        state.currentTurn = nextTurn

        val movePush = RoomMovePush.newBuilder()
            .setRoomId(state.roomId)
            .setMove(moveRecord)
            .setNextTurn(nextTurn)
            .build()
        for (roomPlayer in state.playerId2RoomPlayerStateMap.values) {
            if (roomPlayer.online) {
                postGamePushToPlayer(roomPlayer, movePush)
            }
        }

        if (won) {
            finishGame(actor, winner = player, reason = GameOverReason.GameOverFiveInRow)
        } else if (full) {
            finishGame(actor, winner = null, reason = GameOverReason.GameOverBoardFull)
        }

        return RoomMoveResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理认输并按对手获胜结算对局。
     */
    suspend fun handleRoomResign(
        actor: Actor<RoomActorId, RoomActorState>,
        playerId: Long,
    ): RoomResignResp {
        val state = actor.state
        if (state.finished) {
            return RoomResignResp.newBuilder().setCode(ErrorCode.RoomAlreadyFinished).build()
        }
        val resigningPlayer = state.playerId2RoomPlayerStateMap[playerId]
            ?: return RoomResignResp.newBuilder().setCode(ErrorCode.RoomNotFound).build()
        state.replayActions.add(RecordedAction(ReplayActionKind.ReplayResign.number, resigningPlayer.color.number))
        val winner = state.opponentOf(playerId)
        finishGame(actor, winner = winner, reason = GameOverReason.GameOverResign)
        return RoomResignResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：记录求和方并通知对手处理求和。
     */
    fun handleRoomDrawOffer(state: RoomActorState, playerId: Long): RoomDrawOfferResp {
        if (state.finished) {
            return RoomDrawOfferResp.newBuilder().setCode(ErrorCode.RoomAlreadyFinished).build()
        }
        val player = state.playerId2RoomPlayerStateMap[playerId]
            ?: return RoomDrawOfferResp.newBuilder().setCode(ErrorCode.RoomNotFound).build()
        if (state.pendingDrawOfferBy != null) {
            return RoomDrawOfferResp.newBuilder().setCode(ErrorCode.RoomDrawAlreadyPending).build()
        }

        state.replayActions.add(RecordedAction(ReplayActionKind.ReplayOfferDraw.number, player.color.number))
        state.pendingDrawOfferBy = playerId
        val opponent = state.opponentOf(playerId)
        if (opponent != null && opponent.online) {
            postGamePushToPlayer(
                opponent,
                RoomDrawOfferPush.newBuilder()
                    .setRoomId(state.roomId)
                    .setFromPlayerId(playerId)
                    .setFromNickname(player.brief.nickname)
                    .build(),
            )
        }
        return RoomDrawOfferResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理对手的求和答复，同意时按和棋结算。
     */
    suspend fun handleRoomDrawRespond(
        actor: Actor<RoomActorId, RoomActorState>,
        playerId: Long,
        request: RoomDrawRespondReq,
    ): RoomDrawRespondResp {
        val state = actor.state
        if (state.finished) {
            return RoomDrawRespondResp.newBuilder().setCode(ErrorCode.RoomAlreadyFinished).build()
        }
        val respondingPlayer = state.playerId2RoomPlayerStateMap[playerId]
            ?: return RoomDrawRespondResp.newBuilder().setCode(ErrorCode.RoomNotFound).build()
        val pendingDrawOfferPlayerId = state.pendingDrawOfferBy
        if (pendingDrawOfferPlayerId == null || pendingDrawOfferPlayerId == playerId) {
            return RoomDrawRespondResp.newBuilder().setCode(ErrorCode.RoomDrawNoPending).build()
        }

        state.pendingDrawOfferBy = null
        val drawAction = if (request.accept) {
            ReplayActionKind.ReplayAcceptDraw
        } else {
            ReplayActionKind.ReplayRejectDraw
        }
        state.replayActions.add(RecordedAction(drawAction.number, respondingPlayer.color.number))
        val resultPush = RoomDrawResultPush.newBuilder()
            .setRoomId(state.roomId)
            .setAccepted(request.accept)
            .setResponderId(playerId)
            .build()
        for (roomPlayer in state.playerId2RoomPlayerStateMap.values) {
            if (roomPlayer.online) {
                postGamePushToPlayer(roomPlayer, resultPush)
            }
        }

        if (request.accept) {
            finishGame(actor, winner = null, reason = GameOverReason.GameOverDrawAgree)
        }
        return RoomDrawRespondResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验房间成员和消息内容，保存房间聊天并推送双方。
     */
    fun handleRoomChatSend(
        state: RoomActorState,
        playerId: Long,
        request: ChatSendReq,
    ): ChatSendResp {
        val player = state.playerId2RoomPlayerStateMap[playerId]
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
        for (roomPlayer in state.playerId2RoomPlayerStateMap.values) {
            if (roomPlayer.online) {
                postGamePushToPlayer(roomPlayer, push)
            }
        }
        return ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：返回当前房间最近的聊天记录。
     */
    fun handleRoomChatHistory(state: RoomActorState): ChatHistoryResp {
        val chatHistoryResponse = ChatHistoryResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setChannel(ChatChannel.ChatRoom)
            .setTargetId(state.roomId)
            .addAllMessages(state.recentChats)
            .build()
        return chatHistoryResponse
    }

    /*
     功能：结束对局，通知双方结算并清理房间路由。
     */
    private suspend fun finishGame(
        actor: Actor<RoomActorId, RoomActorState>,
        winner: RoomPlayerState?,
        reason: GameOverReason,
    ) {
        val state = actor.state
        if (state.finished) {
            return
        }
        state.finished = true
        state.pendingDrawOfferBy = null

        // 先回复玩家当前的房间请求，再回调 Game 结算，避免两个 Actor 相互等待。
        val finishedReplay = DbReplay(
            _id = state.replayId,
            endedAt = GameClock.now(),
            players = state.playerId2RoomPlayerStateMap.values.sortedBy { it.color.number }.map { roomPlayer ->
                ReplayParticipant(roomPlayer.playerId, roomPlayer.brief.nickname, roomPlayer.color.number)
            },
            boardSize = state.board.boardSize,
            moveCount = state.board.totalSteps,
            winnerColor = (winner?.color ?: PieceColor.PieceNone).number,
            endReason = reason.number,
            actions = state.replayActions.toList(),
        )
        val taskMinMovesPerPlayer = MatchConfigModule.taskMinMovesPerPlayer
        actor.onClose {
            try {
                archiveWithRetry(finishedReplay)
            } finally {
                settleFinishedRoom(state, winner, reason, finishedReplay, taskMinMovesPerPlayer)
            }
        }
        actor.close()
    }

    /*
     功能：以同一棋谱 ID 重试终局写入，记录最终失败并让房间继续结算。
     */
    private suspend fun archiveWithRetry(finishedReplay: DbReplay) {
        for (attempt in 1..3) {
            try {
                replayArchiveService.archiveFinishedGame(finishedReplay)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                logger.error(failure) { "终局棋谱写入失败: replayId=${finishedReplay._id}, attempt=$attempt" }
                if (attempt < 3) {
                    delay(250L * attempt)
                }
            }
        }
    }

    /*
     功能：对已结束的房间发起双方结算并推送终局结果。
     */
    private suspend fun settleFinishedRoom(
        state: RoomActorState, winner: RoomPlayerState?, reason: GameOverReason,
        finishedReplay: DbReplay, taskMinMovesPerPlayer: Int,
    ) {
        Cluster.postCenter { stub ->
            stub.roomFinished(
                CenterRoomFinishedAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .addAllPlayerIds(state.playerId2RoomPlayerStateMap.keys)
                    .build(),
            )
        }

        val winnerColor = winner?.color ?: PieceColor.PieceNone
        val winnerId = winner?.playerId ?: 0L
        val details = mutableListOf<PlayerSettleDetail>()

        for (roomPlayer in state.playerId2RoomPlayerStateMap.values) {
            val outcome: Int
            val beansDelta: Long
            val scoreDelta: Int
            if (winner == null) {
                outcome = 3
                beansDelta = MatchConfigModule.drawRefundBeans
                scoreDelta = MatchConfigModule.scoreDrawDelta
            } else if (roomPlayer.playerId == winner.playerId) {
                outcome = 1
                beansDelta = MatchConfigModule.winRewardBeans
                scoreDelta = MatchConfigModule.scoreWinDelta
            } else {
                outcome = 2
                beansDelta = 0L
                scoreDelta = MatchConfigModule.scoreLoseDelta
            }

            var newBeans = (roomPlayer.brief.beans + beansDelta).coerceAtLeast(0L)
            var newScore = (roomPlayer.brief.score + scoreDelta).coerceAtLeast(0)

            val settleResp = Cluster.callGame(roomPlayer.gameNodeId) { stub ->
                stub.notifyGameSettle(
                    GameSettleAsk.newBuilder()
                        .setPlayerId(roomPlayer.playerId)
                        .setRoomId(state.roomId)
                        .setReplayId(finishedReplay._id)
                        .setEndedAtMillis(finishedReplay.endedAt.toEpochMilliseconds())
                        .setMoveCount(finishedReplay.moveCount)
                        .setTaskMinMovesPerPlayer(taskMinMovesPerPlayer)
                        .setOutcome(outcome)
                        .setBeansDelta(beansDelta)
                        .setScoreDelta(scoreDelta)
                        .setWinnerColor(winnerColor)
                        .setWinnerPlayerId(winnerId)
                        .setReason(reason)
                        .build(),
                )
            }
            if (settleResp != null && settleResp.ok) {
                newBeans = settleResp.newBeans
                newScore = settleResp.newScore
            }

            details.add(
                PlayerSettleDetail.newBuilder()
                    .setPlayerId(roomPlayer.playerId)
                    .setNickname(roomPlayer.brief.nickname)
                    .setColor(roomPlayer.color)
                    .setBeansDelta(beansDelta)
                    .setNewBeans(newBeans)
                    .setScoreDelta(scoreDelta)
                    .setNewScore(newScore)
                    .build(),
            )
        }

        val gameOverPush = RoomGameOverPush.newBuilder()
            .setRoomId(state.roomId)
            .setWinnerColor(winnerColor)
            .setWinnerPlayerId(winnerId)
            .setReason(reason)
            .addAllDetails(details)
            .build()
        for (roomPlayer in state.playerId2RoomPlayerStateMap.values) {
            if (roomPlayer.online) {
                postGamePushToPlayer(roomPlayer, gameOverPush)
            }
        }

        logger.info { "对局终局结算完成: roomId=${state.roomId}, winner=$winnerId, reason=$reason" }
    }

    /*
     功能：组装包含棋盘、最后一手、双方状态和最近聊天的重连快照。
     */
    private fun buildSnapshot(state: RoomActorState): RoomSnapshotPush {
        val snapshotBuilder = RoomSnapshotPush.newBuilder()
            .setRoomId(state.roomId)
            .addAllPlayers(state.playerId2RoomPlayerStateMap.values.map { it.toProto() })
            .addAllBoard(state.board.toBoardList())
            .setCurrentTurn(state.currentTurn)
            .setTotalSteps(state.board.totalSteps)
            .setFinished(state.finished)
            .setPendingDrawOfferBy(state.pendingDrawOfferBy ?: 0L)
            .addAllRecentChats(state.recentChats)
        val lastMoveRecord = state.board.lastMove
        if (lastMoveRecord != null) {
            snapshotBuilder.setLastMove(lastMoveRecord)
        }
        return snapshotBuilder.build()
    }

    /*
     功能：经玩家所在的 Game 节点投递客户端推送。
     */
    private fun postGamePushToPlayer(player: RoomPlayerState, message: Message) {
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
