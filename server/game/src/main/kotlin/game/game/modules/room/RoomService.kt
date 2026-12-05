package game.game.modules.room

import game.common.actor.Actor
import game.common.modules.event.EventService
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.common.xls.EGameType
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.model.PlayerActorId
import game.game.modules.rank.RankService
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GameType
import game.proto.RoomDrawOfferResp
import game.proto.RoomDrawRespondReq
import game.proto.RoomDrawRespondResp
import game.proto.RoomMoveReq
import game.proto.RoomMoveResp
import game.proto.RoomResignResp
import game.rpc.proto.GameSettleAnswer
import game.rpc.proto.GameSettleAsk
import game.rpc.proto.RoomChatHistoryAsk
import game.rpc.proto.RoomChatSendAsk
import game.rpc.proto.RoomDrawOfferAsk
import game.rpc.proto.RoomDrawRespondAsk
import game.rpc.proto.RoomMoveAsk
import game.rpc.proto.RoomResignAsk
import game.rpc.proto.RoomRpcServiceGrpcKt.RoomRpcServiceCoroutineStub

object RoomService : IService {
    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：将对局结算计入玩家主档，同步余额、积分和战绩。
     */
    suspend fun applyGameSettlement(
        actor: Actor<PlayerActorId, Player>,
        req: GameSettleAsk,
    ): GameSettleAnswer {
        if (!actor.hasState()) {
            return GameSettleAnswer.newBuilder().setOk(false).build()
        }
        val state = actor.state
        if (state.roomId == req.roomId && state.activeGameType == GameType.GameGomoku) {
            state.roomId = null
            state.roomNodeId = null
            state.activeGameType = GameType.GameUnknown
        }
        if (state.matchingGameType == GameType.GameGomoku) {
            state.matchingGameType = GameType.GameUnknown
            state.matchingTierId = 0
        }

        val playerBeforeSettlement = state.dbPlayer
        val newBeans = (playerBeforeSettlement.beans + req.beansDelta).coerceAtLeast(0L)
        val newScore = (playerBeforeSettlement.score + req.scoreDelta).coerceAtLeast(0)
        val settledPlayer = playerBeforeSettlement.copy(
            beans = newBeans,
            score = newScore,
            wins = if (req.outcome == 1) {
                playerBeforeSettlement.wins + 1
            } else {
                playerBeforeSettlement.wins
            },
            losses = if (req.outcome == 2) {
                playerBeforeSettlement.losses + 1
            } else {
                playerBeforeSettlement.losses
            },
            draws = if (req.outcome == 3) {
                playerBeforeSettlement.draws + 1
            } else {
                playerBeforeSettlement.draws
            },
        )
        state.dbPlayer = settledPlayer
        eventService.sendEventData(
            PlayerGameSettledEventData.fromGomoku(
                player = state,
                settlement = req,
                nowMillis = GameClock.nowMillis(),
            ),
        )

        val latestPlayer = state.dbPlayer
        rankService.syncPlayerRank(latestPlayer)
        playerService.postCenterUpdatePlayerBrief(latestPlayer, online = true)
        playerService.postPlayerInfoSync(state)

        return GameSettleAnswer.newBuilder()
            .setOk(true)
            .setNewBeans(newBeans)
            .setNewScore(newScore)
            .build()
    }

    /*
     功能：在玩家的当前房间节点执行操作，并提供已绑定的房间 ID。
     */
    private suspend fun <R> callCurrentRoom(player: Player, call: suspend RoomRpcServiceCoroutineStub.(Long) -> R): R? {
        if (player.activeGameType != GameType.GameGomoku) {
            return null
        }
        val roomId = player.roomId ?: return null
        val nodeId = player.roomNodeId ?: return null
        return Cluster.callRoom(nodeId) { stub -> stub.call(roomId) }
    }

    /*
     功能：通过 Room 的 RoomChatHistory RPC 处理读取房间聊天历史，将结果返回当前玩家。
     */
    suspend fun handleRoomChatHistory(player: Player) {
        val response = callCurrentRoom(player) { roomId ->
            roomChatHistory(
                RoomChatHistoryAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：通过 Room 的 RoomChatSend RPC 处理发送房间聊天消息，将结果返回当前玩家。
     */
    suspend fun handleRoomChatSend(player: Player, request: ChatSendReq) {
        val response = callCurrentRoom(player) { roomId ->
            roomChatSend(
                RoomChatSendAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：通过 Room 的 RoomDrawOffer RPC 处理发起求和，将结果返回当前玩家。
     */
    suspend fun handleRoomDrawOffer(player: Player) {
        val response = callCurrentRoom(player) { roomId ->
            roomDrawOffer(
                RoomDrawOfferAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: RoomDrawOfferResp.newBuilder().setCode(ErrorCode.RoomNotFound).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：通过 Room 的 RoomDrawRespond RPC 处理回应求和，将结果返回当前玩家。
     */
    suspend fun handleRoomDrawRespond(player: Player, request: RoomDrawRespondReq) {
        val response = callCurrentRoom(player) { roomId ->
            roomDrawRespond(
                RoomDrawRespondAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: RoomDrawRespondResp.newBuilder().setCode(ErrorCode.RoomNotFound).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：通过 Room 的 RoomMove RPC 处理落子，将结果返回当前玩家。
     */
    suspend fun handleRoomMove(player: Player, request: RoomMoveReq) {
        val response = callCurrentRoom(player) { roomId ->
            roomMove(
                RoomMoveAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: RoomMoveResp.newBuilder().setCode(ErrorCode.RoomNotFound).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：通过 Room 的 RoomResign RPC 处理认输，将结果返回当前玩家。
     */
    suspend fun handleRoomResign(player: Player) {
        val response = callCurrentRoom(player) { roomId ->
            roomResign(
                RoomResignAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: RoomResignResp.newBuilder().setCode(ErrorCode.RoomNotFound).build()
        playerService.postToClient(player, response)
    }
}
