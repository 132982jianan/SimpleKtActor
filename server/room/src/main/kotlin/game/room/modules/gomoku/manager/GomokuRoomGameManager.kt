package game.room.modules.gomoku.manager

import com.google.protobuf.Message
import game.common.actor.Actor
import game.common.db.DbGomokuReplay
import game.common.db.model.GomokuRecordedAction
import game.common.db.model.GomokuReplayParticipant
import game.common.modules.chat.config.ChatConfigModule
import game.common.modules.gomoku.GomokuReplayArchiveService
import game.common.modules.gomoku.config.GomokuConfigModule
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
import game.proto.ErrorCode
import game.proto.GomokuDrawOfferPush
import game.proto.GomokuDrawOfferResp
import game.proto.GomokuDrawRespondReq
import game.proto.GomokuDrawRespondResp
import game.proto.GomokuDrawResultPush
import game.proto.GomokuGameOverPush
import game.proto.GomokuGameOverReason
import game.proto.GomokuMovePush
import game.proto.GomokuMoveReq
import game.proto.GomokuMoveResp
import game.proto.GomokuPieceColor
import game.proto.GomokuPlayerStatusPush
import game.proto.GomokuReplayActionKind
import game.proto.GomokuResignResp
import game.proto.GomokuRoomSnapshotPush
import game.proto.GomokuSettleDetail
import game.room.modules.gomoku.model.GomokuRoomActorId
import game.room.modules.gomoku.model.GomokuRoomActorState
import game.room.modules.gomoku.model.GomokuRoomPlayerState
import game.rpc.proto.CenterGomokuRoomFinishedAsk
import game.rpc.proto.GameGomokuSettleAsk
import game.rpc.proto.GamePushPlayerAsk
import game.rpc.proto.GomokuRoomCreateAnswer
import game.rpc.proto.GomokuRoomCreateAsk
import game.rpc.proto.GomokuRoomPlayerOfflineAnswer
import game.rpc.proto.GomokuRoomPlayerOfflineAsk
import game.rpc.proto.GomokuRoomPlayerReconnectAnswer
import game.rpc.proto.GomokuRoomPlayerReconnectAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/*
 功能：五子棋对局规则、断线重连快照恢复、房间聊天与终局结算管理器。
 */
object GomokuRoomGameManager : IService {
    private val gomokuReplayArchiveService: GomokuReplayArchiveService
        get() = SingletonFactory.getInst(GomokuReplayArchiveService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    /*
     功能：初始化新建五子棋对局房间并向双方下发首帧全量棋盘快照。
     */
    suspend fun handleCreate(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        req: GomokuRoomCreateAsk,
    ): GomokuRoomCreateAnswer {
        if (req.playersList.size != 2) {
            actor.close()
            return GomokuRoomCreateAnswer.newBuilder().setOk(false).setMessage("房间必须恰好包含 2 名玩家").build()
        }

        val state = GomokuRoomActorState(roomId = actor.actorId.roomId, replayId = idService.newGomokuReplayId())
        for (initPlayer in req.playersList) {
            val color = GomokuPieceColor.forNumber(initPlayer.color) ?: GomokuPieceColor.GomokuPieceBlack
            val roomPlayerState = GomokuRoomPlayerState(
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
        logger.info { "GomokuRoomActor 创建完成: roomId=${state.roomId}, players=${state.playerId2RoomPlayerStateMap.keys}" }
        return GomokuRoomCreateAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：处理五子棋房间内玩家重连，刷新新 Game 节点并推送全量快照与对手在线状态。
     */
    fun handleReconnect(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        req: GomokuRoomPlayerReconnectAsk,
    ): GomokuRoomPlayerReconnectAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return GomokuRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.GomokuRoomNotFound).build()
        }
        val state = actor.state
        val player = state.playerId2RoomPlayerStateMap[req.playerId]
            ?: return GomokuRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.GomokuRoomNotFound).build()

        player.gameNodeId = NodeId(req.newGameNodeId)
        player.brief = req.latestBrief
        player.online = true

        val opponent = state.opponentOf(req.playerId)
        if (opponent != null && opponent.online) {
            postGamePushToPlayer(
                opponent,
                GomokuPlayerStatusPush.newBuilder()
                    .setRoomId(state.roomId)
                    .setPlayerId(req.playerId)
                    .setOnline(true)
                    .build(),
            )
        }

        postGamePushToPlayer(player, buildSnapshot(state))
        logger.info { "玩家重连恢复五子棋房间成功: roomId=${state.roomId}, playerId=${req.playerId}, newGame=${req.newGameNodeId}" }
        return GomokuRoomPlayerReconnectAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理五子棋房间内玩家离线（不判负、保留纯内存房间并通知对手状态）。
     */
    fun handleOffline(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        req: GomokuRoomPlayerOfflineAsk,
    ): GomokuRoomPlayerOfflineAnswer {
        if (!actor.hasState() || actor.state.finished) {
            return GomokuRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.GomokuRoomNotFound).build()
        }
        val state = actor.state
        val player = state.playerId2RoomPlayerStateMap[req.playerId]
            ?: return GomokuRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.GomokuRoomNotFound).build()

        player.online = false
        val opponent = state.opponentOf(req.playerId)
        if (opponent != null && opponent.online) {
            postGamePushToPlayer(
                opponent,
                GomokuPlayerStatusPush.newBuilder()
                    .setRoomId(state.roomId)
                    .setPlayerId(req.playerId)
                    .setOnline(false)
                    .build(),
            )
        }
        logger.info { "五子棋房间内玩家离线（不判负、保留纯内存房间）: roomId=${state.roomId}, playerId=${req.playerId}" }
        return GomokuRoomPlayerOfflineAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验轮次和落子位置，更新棋盘并检查终局。
     */
    suspend fun handleGomokuMove(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        playerId: Long,
        request: GomokuMoveReq,
    ): GomokuMoveResp {
        val state = actor.state
        if (state.finished) {
            return GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuAlreadyFinished).build()
        }
        val player = state.playerId2RoomPlayerStateMap[playerId]
            ?: return GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        if (player.color != state.currentTurn) {
            return GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuNotYourTurn).build()
        }

        if (!state.board.isInBounds(request.x, request.y)) {
            return GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuOutOfBounds).build()
        }
        if (!state.board.isEmpty(request.x, request.y)) {
            return GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuCellOccupied).build()
        }

        val now = GameClock.nowMillis()
        val moveRecord = state.board.place(request.x, request.y, player.color, playerId, now)
        state.pendingDrawOfferBy = null

        state.replayActions.add(
            GomokuRecordedAction(GomokuReplayActionKind.GomokuReplayMove.number, player.color.number, request.x, request.y),
        )

        val won = state.board.checkWinAt(request.x, request.y, player.color)
        val full = !won && state.board.isFull()
        val nextTurn = if (won || full) {
            GomokuPieceColor.GomokuPieceNone
        } else if (state.currentTurn == GomokuPieceColor.GomokuPieceBlack) {
            GomokuPieceColor.GomokuPieceWhite
        } else {
            GomokuPieceColor.GomokuPieceBlack
        }
        state.currentTurn = nextTurn

        val movePush = GomokuMovePush.newBuilder()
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
            finishGame(actor, winner = player, reason = GomokuGameOverReason.GomokuGameOverFiveInRow)
        } else if (full) {
            finishGame(actor, winner = null, reason = GomokuGameOverReason.GomokuGameOverBoardFull)
        }

        return GomokuMoveResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理认输并按对手获胜结算对局。
     */
    suspend fun handleGomokuResign(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        playerId: Long,
    ): GomokuResignResp {
        val state = actor.state
        if (state.finished) {
            return GomokuResignResp.newBuilder().setCode(ErrorCode.GomokuAlreadyFinished).build()
        }
        val resigningPlayer = state.playerId2RoomPlayerStateMap[playerId]
            ?: return GomokuResignResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        state.replayActions.add(
            GomokuRecordedAction(GomokuReplayActionKind.GomokuReplayResign.number, resigningPlayer.color.number),
        )
        val winner = state.opponentOf(playerId)
        finishGame(actor, winner = winner, reason = GomokuGameOverReason.GomokuGameOverResign)
        return GomokuResignResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：记录求和方并通知对手处理求和。
     */
    fun handleGomokuDrawOffer(state: GomokuRoomActorState, playerId: Long): GomokuDrawOfferResp {
        if (state.finished) {
            return GomokuDrawOfferResp.newBuilder().setCode(ErrorCode.GomokuAlreadyFinished).build()
        }
        val player = state.playerId2RoomPlayerStateMap[playerId]
            ?: return GomokuDrawOfferResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        if (state.pendingDrawOfferBy != null) {
            return GomokuDrawOfferResp.newBuilder().setCode(ErrorCode.GomokuDrawAlreadyPending).build()
        }

        state.replayActions.add(
            GomokuRecordedAction(GomokuReplayActionKind.GomokuReplayOfferDraw.number, player.color.number),
        )
        state.pendingDrawOfferBy = playerId
        val opponent = state.opponentOf(playerId)
        if (opponent != null && opponent.online) {
            postGamePushToPlayer(
                opponent,
                GomokuDrawOfferPush.newBuilder()
                    .setRoomId(state.roomId)
                    .setFromPlayerId(playerId)
                    .setFromNickname(player.brief.nickname)
                    .build(),
            )
        }
        return GomokuDrawOfferResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理对手的求和答复，同意时按和棋结算。
     */
    suspend fun handleGomokuDrawRespond(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        playerId: Long,
        request: GomokuDrawRespondReq,
    ): GomokuDrawRespondResp {
        val state = actor.state
        if (state.finished) {
            return GomokuDrawRespondResp.newBuilder().setCode(ErrorCode.GomokuAlreadyFinished).build()
        }
        val respondingPlayer = state.playerId2RoomPlayerStateMap[playerId]
            ?: return GomokuDrawRespondResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        val pendingDrawOfferPlayerId = state.pendingDrawOfferBy
        if (pendingDrawOfferPlayerId == null || pendingDrawOfferPlayerId == playerId) {
            return GomokuDrawRespondResp.newBuilder().setCode(ErrorCode.GomokuDrawNoPending).build()
        }

        state.pendingDrawOfferBy = null
        val drawAction = if (request.accept) {
            GomokuReplayActionKind.GomokuReplayAcceptDraw
        } else {
            GomokuReplayActionKind.GomokuReplayRejectDraw
        }
        state.replayActions.add(GomokuRecordedAction(drawAction.number, respondingPlayer.color.number))
        val resultPush = GomokuDrawResultPush.newBuilder()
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
            finishGame(actor, winner = null, reason = GomokuGameOverReason.GomokuGameOverDrawAgree)
        }
        return GomokuDrawRespondResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验房间成员和消息内容，保存五子棋房间聊天并推送双方。
     */
    fun handleGomokuRoomChatSend(
        state: GomokuRoomActorState,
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
     功能：返回当前五子棋房间最近的聊天记录。
     */
    fun handleGomokuRoomChatHistory(state: GomokuRoomActorState): ChatHistoryResp {
        return ChatHistoryResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setChannel(ChatChannel.ChatRoom)
            .setTargetId(state.roomId)
            .addAllMessages(state.recentChats)
            .build()
    }

    /*
     功能：结束五子棋对局，通知双方结算并清理房间路由。
     */
    private suspend fun finishGame(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        winner: GomokuRoomPlayerState?,
        reason: GomokuGameOverReason,
    ) {
        val state = actor.state
        if (state.finished) {
            return
        }
        state.finished = true
        state.pendingDrawOfferBy = null

        // 先回复玩家当前的房间请求，再回调 Game 结算，避免两个 Actor 相互等待。
        val finishedReplay = DbGomokuReplay(
            _id = state.replayId,
            endedAt = GameClock.now(),
            players = state.playerId2RoomPlayerStateMap.values.sortedBy { it.color.number }.map { roomPlayer ->
                GomokuReplayParticipant(roomPlayer.playerId, roomPlayer.brief.nickname, roomPlayer.color.number)
            },
            boardSize = state.board.boardSize,
            moveCount = state.board.totalSteps,
            winnerColor = (winner?.color ?: GomokuPieceColor.GomokuPieceNone).number,
            endReason = reason.number,
            actions = state.replayActions.toList(),
        )
        val taskMinMovesPerPlayer = GomokuConfigModule.taskMinMovesPerPlayer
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
    private suspend fun archiveWithRetry(finishedReplay: DbGomokuReplay) {
        for (attempt in 1..3) {
            try {
                gomokuReplayArchiveService.archiveFinishedGame(finishedReplay)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                logger.error(failure) { "五子棋终局棋谱写入失败: replayId=${finishedReplay._id}, attempt=$attempt" }
                if (attempt < 3) {
                    delay(250L * attempt)
                }
            }
        }
    }

    /*
     功能：对已结束的五子棋房间发起双方结算并推送终局结果。
     */
    private suspend fun settleFinishedRoom(
        state: GomokuRoomActorState,
        winner: GomokuRoomPlayerState?,
        reason: GomokuGameOverReason,
        finishedReplay: DbGomokuReplay,
        taskMinMovesPerPlayer: Int,
    ) {
        Cluster.postCenter { stub ->
            stub.gomokuRoomFinished(
                CenterGomokuRoomFinishedAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .addAllPlayerIds(state.playerId2RoomPlayerStateMap.keys)
                    .build(),
            )
        }

        val winnerColor = winner?.color ?: GomokuPieceColor.GomokuPieceNone
        val winnerId = winner?.playerId ?: 0L
        val details = mutableListOf<GomokuSettleDetail>()

        for (roomPlayer in state.playerId2RoomPlayerStateMap.values) {
            val outcome: Int
            val beansDelta: Long
            val scoreDelta: Int
            if (winner == null) {
                outcome = 3
                beansDelta = GomokuConfigModule.drawRefundBeans
                scoreDelta = GomokuConfigModule.scoreDrawDelta
            } else if (roomPlayer.playerId == winner.playerId) {
                outcome = 1
                beansDelta = GomokuConfigModule.winRewardBeans
                scoreDelta = GomokuConfigModule.scoreWinDelta
            } else {
                outcome = 2
                beansDelta = 0L
                scoreDelta = GomokuConfigModule.scoreLoseDelta
            }

            var newBeans = (roomPlayer.brief.beans + beansDelta).coerceAtLeast(0L)
            var newScore = (roomPlayer.brief.score + scoreDelta).coerceAtLeast(0)

            val settleResp = Cluster.callGame(roomPlayer.gameNodeId) { stub ->
                stub.notifyGomokuGameSettle(
                    GameGomokuSettleAsk.newBuilder()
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
                GomokuSettleDetail.newBuilder()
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

        val gameOverPush = GomokuGameOverPush.newBuilder()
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

        logger.info { "五子棋对局终局结算完成: roomId=${state.roomId}, winner=$winnerId, reason=$reason" }
    }

    /*
     功能：组装包含棋盘、最后一手、双方状态和最近聊天的五子棋重连快照。
     */
    private fun buildSnapshot(state: GomokuRoomActorState): GomokuRoomSnapshotPush {
        val snapshotBuilder = GomokuRoomSnapshotPush.newBuilder()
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
    private fun postGamePushToPlayer(player: GomokuRoomPlayerState, message: Message) {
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
