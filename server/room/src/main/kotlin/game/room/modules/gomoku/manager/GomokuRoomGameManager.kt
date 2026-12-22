package game.room.modules.gomoku.manager

import game.room.modules.gomoku.actor.GomokuRoomActor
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
import game.room.modules.gomoku.actor.GomokuRoomActorId
import game.room.modules.gomoku.actor.GomokuRoomActorState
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
        gomokuRoomActor: GomokuRoomActor,
        gomokuRoomCreateAsk: GomokuRoomCreateAsk,
    ): GomokuRoomCreateAnswer {
        // 1. 校验参战人数恰好为 2 人，不合法时直接关闭房间 Actor
        if (gomokuRoomCreateAsk.playersList.size != 2) {
            gomokuRoomActor.close()
            return GomokuRoomCreateAnswer.newBuilder().setOk(false).setMessage("房间必须恰好包含 2 名玩家").build()
        }

        // 2. 初始化五子棋房间状态并登记黑白双方玩家路由与执子颜色
        val state = GomokuRoomActorState(roomId = gomokuRoomActor.actorId.roomId, replayId = idService.newGomokuReplayId())
        for (initPlayer in gomokuRoomCreateAsk.playersList) {
            val color = GomokuPieceColor.forNumber(initPlayer.color) ?: GomokuPieceColor.GomokuPieceBlack
            val roomPlayerState = GomokuRoomPlayerState(
                brief = initPlayer.brief,
                gameNodeId = NodeId(initPlayer.gameNodeId),
                color = color,
                online = true,
            )
            state.playerId2RoomPlayerStateMap[roomPlayerState.playerId] = roomPlayerState
        }
        gomokuRoomActor.state = state

        // 3. 构建首帧全量棋盘快照并推送给双方玩家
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
        gomokuRoomActor: GomokuRoomActor,
        gomokuRoomPlayerReconnectAsk: GomokuRoomPlayerReconnectAsk,
    ): GomokuRoomPlayerReconnectAnswer {
        // 1. 校验房间未结束并定位重连玩家，刷新其 Game 节点与在线状态
        if (!gomokuRoomActor.hasState() || gomokuRoomActor.state.finished) {
            return GomokuRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.GomokuRoomNotFound).build()
        }
        val state = gomokuRoomActor.state
        val player = state.playerId2RoomPlayerStateMap[gomokuRoomPlayerReconnectAsk.playerId]
            ?: return GomokuRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.GomokuRoomNotFound).build()

        player.gameNodeId = NodeId(gomokuRoomPlayerReconnectAsk.newGameNodeId)
        player.brief = gomokuRoomPlayerReconnectAsk.latestBrief
        player.online = true

        // 2. 通知在线对手该玩家已重连，并向本人补发全量棋盘快照
        val opponent = state.opponentOf(gomokuRoomPlayerReconnectAsk.playerId)
        if (opponent != null && opponent.online) {
            postGamePushToPlayer(
                opponent,
                GomokuPlayerStatusPush.newBuilder()
                    .setRoomId(state.roomId)
                    .setPlayerId(gomokuRoomPlayerReconnectAsk.playerId)
                    .setOnline(true)
                    .build(),
            )
        }

        postGamePushToPlayer(player, buildSnapshot(state))
        logger.info { "玩家重连恢复五子棋房间成功: roomId=${state.roomId}, playerId=${gomokuRoomPlayerReconnectAsk.playerId}, newGame=${gomokuRoomPlayerReconnectAsk.newGameNodeId}" }
        return GomokuRoomPlayerReconnectAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理五子棋房间内玩家离线（不判负、保留纯内存房间并通知对手状态）。
     */
    fun handleOffline(
        gomokuRoomActor: GomokuRoomActor,
        gomokuRoomPlayerOfflineAsk: GomokuRoomPlayerOfflineAsk,
    ): GomokuRoomPlayerOfflineAnswer {
        // 1. 校验房间状态并定位离线玩家，将其标记为离线
        if (!gomokuRoomActor.hasState() || gomokuRoomActor.state.finished) {
            return GomokuRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.GomokuRoomNotFound).build()
        }
        val state = gomokuRoomActor.state
        val player = state.playerId2RoomPlayerStateMap[gomokuRoomPlayerOfflineAsk.playerId]
            ?: return GomokuRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.GomokuRoomNotFound).build()

        player.online = false
        // 2. 若对手在线则推送离线状态通知，保留对局等待重连
        val opponent = state.opponentOf(gomokuRoomPlayerOfflineAsk.playerId)
        if (opponent != null && opponent.online) {
            postGamePushToPlayer(
                opponent,
                GomokuPlayerStatusPush.newBuilder()
                    .setRoomId(state.roomId)
                    .setPlayerId(gomokuRoomPlayerOfflineAsk.playerId)
                    .setOnline(false)
                    .build(),
            )
        }
        logger.info { "五子棋房间内玩家离线（不判负、保留纯内存房间）: roomId=${state.roomId}, playerId=${gomokuRoomPlayerOfflineAsk.playerId}" }
        return GomokuRoomPlayerOfflineAnswer.newBuilder().setOk(true).setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验轮次和落子位置，更新棋盘并检查终局。
     */
    suspend fun handleGomokuMove(
        gomokuRoomActor: GomokuRoomActor,
        playerId: Long,
        gomokuMoveReq: GomokuMoveReq,
    ): GomokuMoveResp {
        // 1. 校验对局未结束、落子方轮次及目标格在棋盘内且为空
        val state = gomokuRoomActor.state
        if (state.finished) {
            return GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuAlreadyFinished).build()
        }
        val player = state.playerId2RoomPlayerStateMap[playerId]
            ?: return GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        if (player.color != state.currentTurn) {
            return GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuNotYourTurn).build()
        }

        if (!state.board.isInBounds(gomokuMoveReq.x, gomokuMoveReq.y)) {
            return GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuOutOfBounds).build()
        }
        if (!state.board.isEmpty(gomokuMoveReq.x, gomokuMoveReq.y)) {
            return GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuCellOccupied).build()
        }

        // 2. 落子更新棋盘、清除待处理求和、记录棋谱动作并判定五连胜或满盘和棋
        val now = GameClock.nowMillis()
        val moveRecord = state.board.place(gomokuMoveReq.x, gomokuMoveReq.y, player.color, playerId, now)
        state.pendingDrawOfferBy = null

        state.replayActions.add(
            GomokuRecordedAction(GomokuReplayActionKind.GomokuReplayMove.number, player.color.number, gomokuMoveReq.x, gomokuMoveReq.y),
        )

        val won = state.board.checkWinAt(gomokuMoveReq.x, gomokuMoveReq.y, player.color)
        val full = !won && state.board.isFull()
        val nextTurn = if (won || full) {
            GomokuPieceColor.GomokuPieceNone
        } else if (state.currentTurn == GomokuPieceColor.GomokuPieceBlack) {
            GomokuPieceColor.GomokuPieceWhite
        } else {
            GomokuPieceColor.GomokuPieceBlack
        }
        state.currentTurn = nextTurn

        // 3. 向在线双方广播本次落子并在达成终局条件时触发结算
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
            finishGame(gomokuRoomActor, winner = player, reason = GomokuGameOverReason.GomokuGameOverFiveInRow)
        } else if (full) {
            finishGame(gomokuRoomActor, winner = null, reason = GomokuGameOverReason.GomokuGameOverBoardFull)
        }

        return GomokuMoveResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理认输并按对手获胜结算对局。
     */
    suspend fun handleGomokuResign(
        gomokuRoomActor: GomokuRoomActor,
        playerId: Long,
    ): GomokuResignResp {
        // 1. 校验房间未结束且认输玩家在房内
        val state = gomokuRoomActor.state
        if (state.finished) {
            return GomokuResignResp.newBuilder().setCode(ErrorCode.GomokuAlreadyFinished).build()
        }
        val resigningPlayer = state.playerId2RoomPlayerStateMap[playerId]
            ?: return GomokuResignResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        // 2. 记录认输棋谱动作并判对手获胜进入终局结算
        state.replayActions.add(
            GomokuRecordedAction(GomokuReplayActionKind.GomokuReplayResign.number, resigningPlayer.color.number),
        )
        val winner = state.opponentOf(playerId)
        finishGame(gomokuRoomActor, winner = winner, reason = GomokuGameOverReason.GomokuGameOverResign)
        return GomokuResignResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：记录求和方并通知对手处理求和。
     */
    fun handleGomokuDrawOffer(state: GomokuRoomActorState, playerId: Long): GomokuDrawOfferResp {
        // 1. 校验对局未结束、发起方归属及当前无未决求和请求
        if (state.finished) {
            return GomokuDrawOfferResp.newBuilder().setCode(ErrorCode.GomokuAlreadyFinished).build()
        }
        val player = state.playerId2RoomPlayerStateMap[playerId]
            ?: return GomokuDrawOfferResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        if (state.pendingDrawOfferBy != null) {
            return GomokuDrawOfferResp.newBuilder().setCode(ErrorCode.GomokuDrawAlreadyPending).build()
        }

        // 2. 记录求和动作与待响应标记，并向在线对手推送求和请求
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
        gomokuRoomActor: GomokuRoomActor,
        playerId: Long,
        gomokuDrawRespondReq: GomokuDrawRespondReq,
    ): GomokuDrawRespondResp {
        // 1. 校验对局状态、应答玩家归属以及存在对方发起的待决求和
        val state = gomokuRoomActor.state
        if (state.finished) {
            return GomokuDrawRespondResp.newBuilder().setCode(ErrorCode.GomokuAlreadyFinished).build()
        }
        val respondingPlayer = state.playerId2RoomPlayerStateMap[playerId]
            ?: return GomokuDrawRespondResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        val pendingDrawOfferPlayerId = state.pendingDrawOfferBy
        if (pendingDrawOfferPlayerId == null || pendingDrawOfferPlayerId == playerId) {
            return GomokuDrawRespondResp.newBuilder().setCode(ErrorCode.GomokuDrawNoPending).build()
        }

        // 2. 清除待决求和、写入棋谱记录并向双方广播求和答复结果
        state.pendingDrawOfferBy = null
        val drawAction = if (gomokuDrawRespondReq.accept) {
            GomokuReplayActionKind.GomokuReplayAcceptDraw
        } else {
            GomokuReplayActionKind.GomokuReplayRejectDraw
        }
        state.replayActions.add(GomokuRecordedAction(drawAction.number, respondingPlayer.color.number))
        val resultPush = GomokuDrawResultPush.newBuilder()
            .setRoomId(state.roomId)
            .setAccepted(gomokuDrawRespondReq.accept)
            .setResponderId(playerId)
            .build()
        for (roomPlayer in state.playerId2RoomPlayerStateMap.values) {
            if (roomPlayer.online) {
                postGamePushToPlayer(roomPlayer, resultPush)
            }
        }

        // 3. 若同意求和则立即按协议和棋结束对局
        if (gomokuDrawRespondReq.accept) {
            finishGame(gomokuRoomActor, winner = null, reason = GomokuGameOverReason.GomokuGameOverDrawAgree)
        }
        return GomokuDrawRespondResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验房间成员和消息内容，保存五子棋房间聊天并推送双方。
     */
    fun handleGomokuRoomChatSend(
        state: GomokuRoomActorState,
        playerId: Long,
        chatSendReq: ChatSendReq,
    ): ChatSendResp {
        // 1. 校验发言玩家是否在房内以及内容非空与长度限制
        val player = state.playerId2RoomPlayerStateMap[playerId]
            ?: return ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build()

        val content = chatSendReq.content.trim()
        if (content.isEmpty()) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatEmptyContent).build()
        }
        if (content.length > ChatConfigModule.chatMaxContentLen) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatTooLong).build()
        }

        // 2. 构建聊天消息并追加至房间定长历史队列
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

        // 3. 向在线双方广播房间聊天消息并返回成功
        val push = ChatMessagePush.newBuilder().setMessage(chatMessage).build()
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
        gomokuRoomActor: GomokuRoomActor,
        winner: GomokuRoomPlayerState?,
        reason: GomokuGameOverReason,
    ) {
        // 1. 幂等标记对局结束并清空待决求和，构造终局棋谱归档文档
        val state = gomokuRoomActor.state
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
        // 2. 注册 onClose 归档与双方结算钩子，随后关闭房间 Actor
        val taskMinMovesPerPlayer = GomokuConfigModule.taskMinMovesPerPlayer
        gomokuRoomActor.onClose {
            try {
                archiveWithRetry(finishedReplay)
            } finally {
                settleFinishedRoom(state, winner, reason, finishedReplay, taskMinMovesPerPlayer)
            }
        }
        gomokuRoomActor.close()
    }

    /*
     功能：以同一棋谱 ID 重试终局写入，记录最终失败并让房间继续结算。
     */
    private suspend fun archiveWithRetry(finishedReplay: DbGomokuReplay) {
        // 1. 最多重试 3 次写入五子棋终局棋谱
        for (attempt in 1..3) {
            try {
                gomokuReplayArchiveService.archiveFinishedGame(finishedReplay)
                return
            } catch (cancellationException: CancellationException) {
                throw cancellationException
            } catch (exception: Exception) {
                // 2. 记录异常日志并在剩余重试次数内按线性退避等待后重试
                logger.error(exception) { "五子棋终局棋谱写入失败: replayId=${finishedReplay._id}, attempt=$attempt" }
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
        // 1. 先通知 Center 注销五子棋房间与双方玩家路由
        Cluster.postCenter { stub ->
            stub.gomokuRoomFinished(
                CenterGomokuRoomFinishedAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .addAllPlayerIds(state.playerId2RoomPlayerStateMap.keys)
                    .build(),
            )
        }

        // 2. 逐位计算胜负和棋的豆子与积分增减并回调对应 Game 节点入账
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

            val settleAnswer = Cluster.callGame(roomPlayer.gameNodeId) { stub ->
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
            if (settleAnswer != null && settleAnswer.ok) {
                newBeans = settleAnswer.newBeans
                newScore = settleAnswer.newScore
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

        // 3. 向在线双方广播终局结果与结算明细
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
        // 1. 填充棋盘状态、双方玩家、当前轮次、求和标记与近期聊天记录
        val snapshotBuilder = GomokuRoomSnapshotPush.newBuilder()
            .setRoomId(state.roomId)
            .addAllPlayers(state.playerId2RoomPlayerStateMap.values.map { it.toProto() })
            .addAllBoard(state.board.toBoardList())
            .setCurrentTurn(state.currentTurn)
            .setTotalSteps(state.board.totalSteps)
            .setFinished(state.finished)
            .setPendingDrawOfferBy(state.pendingDrawOfferBy ?: 0L)
            .addAllRecentChats(state.recentChats)
        // 2. 若已产生落子则补充最后一手落子记录并构建快照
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
