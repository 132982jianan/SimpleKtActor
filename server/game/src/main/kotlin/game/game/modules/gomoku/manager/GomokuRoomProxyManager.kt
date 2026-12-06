package game.game.modules.gomoku.manager

import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GameType
import game.proto.GomokuDrawOfferResp
import game.proto.GomokuDrawRespondReq
import game.proto.GomokuDrawRespondResp
import game.proto.GomokuMoveReq
import game.proto.GomokuMoveResp
import game.proto.GomokuResignResp
import game.rpc.proto.GomokuRoomChatHistoryAsk
import game.rpc.proto.GomokuRoomChatSendAsk
import game.rpc.proto.GomokuRoomDrawOfferAsk
import game.rpc.proto.GomokuRoomDrawRespondAsk
import game.rpc.proto.GomokuRoomMoveAsk
import game.rpc.proto.GomokuRoomResignAsk
import game.rpc.proto.GomokuRoomRpcServiceGrpcKt.GomokuRoomRpcServiceCoroutineStub

/*
 功能：Game 侧五子棋对局操作与房间聊天转发管理器。
 */
object GomokuRoomProxyManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private suspend fun <R> callCurrentGomokuRoom(
        player: Player,
        call: suspend GomokuRoomRpcServiceCoroutineStub.(Long) -> R,
    ): R? {
        if (player.activeGameType != GameType.GameGomoku) {
            return null
        }
        val roomId = player.roomId ?: return null
        val nodeId = player.roomNodeId ?: return null
        return Cluster.callGomokuRoom(nodeId) { stub -> stub.call(roomId) }
    }

    suspend fun handleGomokuRoomChatHistory(player: Player) {
        val response = callCurrentGomokuRoom(player) { roomId ->
            gomokuRoomChatHistory(
                GomokuRoomChatHistoryAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom).build()
        playerService.postToClient(player, response)
    }

    suspend fun handleGomokuRoomChatSend(player: Player, request: ChatSendReq) {
        val response = callCurrentGomokuRoom(player) { roomId ->
            gomokuRoomChatSend(
                GomokuRoomChatSendAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build()
        playerService.postToClient(player, response)
    }

    suspend fun handleGomokuDrawOffer(player: Player) {
        val response = callCurrentGomokuRoom(player) { roomId ->
            gomokuDrawOffer(
                GomokuRoomDrawOfferAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: GomokuDrawOfferResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        playerService.postToClient(player, response)
    }

    suspend fun handleGomokuDrawRespond(player: Player, request: GomokuDrawRespondReq) {
        val response = callCurrentGomokuRoom(player) { roomId ->
            gomokuDrawRespond(
                GomokuRoomDrawRespondAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: GomokuDrawRespondResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        playerService.postToClient(player, response)
    }

    suspend fun handleGomokuMove(player: Player, request: GomokuMoveReq) {
        val response = callCurrentGomokuRoom(player) { roomId ->
            gomokuMove(
                GomokuRoomMoveAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        playerService.postToClient(player, response)
    }

    suspend fun handleGomokuResign(player: Player) {
        val response = callCurrentGomokuRoom(player) { roomId ->
            gomokuResign(
                GomokuRoomResignAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: GomokuResignResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        playerService.postToClient(player, response)
    }
}
