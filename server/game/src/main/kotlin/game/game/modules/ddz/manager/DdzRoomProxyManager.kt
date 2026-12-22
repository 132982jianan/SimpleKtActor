package game.game.modules.ddz.manager

import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.DdzBidReq
import game.proto.DdzBidResp
import game.proto.DdzPassResp
import game.proto.DdzPlayReq
import game.proto.DdzPlayResp
import game.proto.DdzTrusteeReq
import game.proto.DdzTrusteeResp
import game.proto.ErrorCode
import game.proto.GameType
import game.rpc.proto.DdzRoomBidAsk
import game.rpc.proto.DdzRoomChatHistoryAsk
import game.rpc.proto.DdzRoomChatSendAsk
import game.rpc.proto.DdzRoomPassAsk
import game.rpc.proto.DdzRoomPlayAsk
import game.rpc.proto.DdzRoomRpcServiceGrpcKt.DdzRoomRpcServiceCoroutineStub
import game.rpc.proto.DdzRoomTrusteeAsk

/*
 功能：Game 斗地主牌桌操作代理管理器，经 Cluster.callDdzRoom 转发叫分/出牌/不出/托管/聊天至 Room 节点。
 */
object DdzRoomProxyManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private suspend fun <R> callCurrentDdzRoom(
        player: Player,
        call: suspend DdzRoomRpcServiceCoroutineStub.(Long) -> R,
    ): R? {
        if (player.activeGameType != GameType.GameDdz) {
            return null
        }
        val roomId = player.roomId ?: return null
        val nodeId = player.roomNodeId ?: return null
        return Cluster.callDdzRoom(nodeId) { stub -> stub.call(roomId) }
    }

    /*
     功能：将玩家叫分请求转发至所在 Room 节点的 DdzRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleDdzBid(player: Player, ddzBidReq: DdzBidReq) {
        val ddzBidResp = callCurrentDdzRoom(player) { roomId ->
            ddzBid(
                DdzRoomBidAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(ddzBidReq)
                    .build(),
            )
        }?.response ?: DdzBidResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        playerService.postToClient(player, ddzBidResp)
    }

    /*
     功能：将玩家出牌请求转发至所在 Room 节点的 DdzRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleDdzPlay(player: Player, ddzPlayReq: DdzPlayReq) {
        val ddzPlayResp = callCurrentDdzRoom(player) { roomId ->
            ddzPlay(
                DdzRoomPlayAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(ddzPlayReq)
                    .build(),
            )
        }?.response ?: DdzPlayResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        playerService.postToClient(player, ddzPlayResp)
    }

    /*
     功能：将玩家不出/过牌请求转发至所在 Room 节点的 DdzRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleDdzPass(player: Player) {
        val ddzPassResp = callCurrentDdzRoom(player) { roomId ->
            ddzPass(
                DdzRoomPassAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: DdzPassResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        playerService.postToClient(player, ddzPassResp)
    }

    /*
     功能：将玩家托管切换请求转发至所在 Room 节点的 DdzRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleDdzTrustee(player: Player, ddzTrusteeReq: DdzTrusteeReq) {
        val ddzTrusteeResp = callCurrentDdzRoom(player) { roomId ->
            ddzTrustee(
                DdzRoomTrusteeAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(ddzTrusteeReq)
                    .build(),
            )
        }?.response ?: DdzTrusteeResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        playerService.postToClient(player, ddzTrusteeResp)
    }

    /*
     功能：将读取斗地主房间聊天历史请求转发至所在 Room 节点，并将结果返回客户端。
     */
    suspend fun handleDdzRoomChatHistory(player: Player) {
        val chatHistoryResp = callCurrentDdzRoom(player) { roomId ->
            ddzRoomChatHistory(
                DdzRoomChatHistoryAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom).build()
        playerService.postToClient(player, chatHistoryResp)
    }

    /*
     功能：将发送斗地主房间聊天消息请求转发至所在 Room 节点，并将结果返回客户端。
     */
    suspend fun handleDdzRoomChatSend(player: Player, chatSendReq: ChatSendReq) {
        val chatSendResp = callCurrentDdzRoom(player) { roomId ->
            ddzRoomChatSend(
                DdzRoomChatSendAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(chatSendReq)
                    .build(),
            )
        }?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build()
        playerService.postToClient(player, chatSendResp)
    }
}
