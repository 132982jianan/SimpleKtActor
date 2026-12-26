package game.game.modules.ddz.manager

import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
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
        playerActorState: PlayerActorState,
        call: suspend DdzRoomRpcServiceCoroutineStub.(Long) -> R,
    ): R? {
        if (playerActorState.activeGameType != GameType.GameDdz) {
            return null
        }
        val roomId = playerActorState.roomId ?: return null
        val nodeId = playerActorState.roomNodeId ?: return null
        return Cluster.callDdzRoom(nodeId) { stub -> stub.call(roomId) }
    }

    /*
     功能：将玩家叫分请求转发至所在 Room 节点的 DdzRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleDdzBid(playerActor: PlayerActor, ddzBidReq: DdzBidReq) {
        val playerActorState = playerActor.state
        val ddzBidResp = callCurrentDdzRoom(playerActorState) { roomId ->
            ddzBid(
                DdzRoomBidAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .setRequest(ddzBidReq)
                    .build(),
            )
        }?.response ?: DdzBidResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        playerService.postToClient(playerActorState, ddzBidResp)
    }

    /*
     功能：将玩家出牌请求转发至所在 Room 节点的 DdzRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleDdzPlay(playerActor: PlayerActor, ddzPlayReq: DdzPlayReq) {
        val playerActorState = playerActor.state
        val ddzPlayResp = callCurrentDdzRoom(playerActorState) { roomId ->
            ddzPlay(
                DdzRoomPlayAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .setRequest(ddzPlayReq)
                    .build(),
            )
        }?.response ?: DdzPlayResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        playerService.postToClient(playerActorState, ddzPlayResp)
    }

    /*
     功能：将玩家不出/过牌请求转发至所在 Room 节点的 DdzRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleDdzPass(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val ddzPassResp = callCurrentDdzRoom(playerActorState) { roomId ->
            ddzPass(
                DdzRoomPassAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: DdzPassResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        playerService.postToClient(playerActorState, ddzPassResp)
    }

    /*
     功能：将玩家托管切换请求转发至所在 Room 节点的 DdzRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleDdzTrustee(playerActor: PlayerActor, ddzTrusteeReq: DdzTrusteeReq) {
        val playerActorState = playerActor.state
        val ddzTrusteeResp = callCurrentDdzRoom(playerActorState) { roomId ->
            ddzTrustee(
                DdzRoomTrusteeAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .setRequest(ddzTrusteeReq)
                    .build(),
            )
        }?.response ?: DdzTrusteeResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        playerService.postToClient(playerActorState, ddzTrusteeResp)
    }

    /*
     功能：将读取斗地主房间聊天历史请求转发至所在 Room 节点，并将结果返回客户端。
     */
    suspend fun handleDdzRoomChatHistory(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val chatHistoryResp = callCurrentDdzRoom(playerActorState) { roomId ->
            ddzRoomChatHistory(
                DdzRoomChatHistoryAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom).build()
        playerService.postToClient(playerActorState, chatHistoryResp)
    }

    /*
     功能：将发送斗地主房间聊天消息请求转发至所在 Room 节点，并将结果返回客户端。
     */
    suspend fun handleDdzRoomChatSend(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        val playerActorState = playerActor.state
        val chatSendResp = callCurrentDdzRoom(playerActorState) { roomId ->
            ddzRoomChatSend(
                DdzRoomChatSendAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .setRequest(chatSendReq)
                    .build(),
            )
        }?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build()
        playerService.postToClient(playerActorState, chatSendResp)
    }
}
