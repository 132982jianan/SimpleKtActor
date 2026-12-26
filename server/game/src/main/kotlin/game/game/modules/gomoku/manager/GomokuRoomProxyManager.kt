package game.game.modules.gomoku.manager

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
        playerActorState: PlayerActorState,
        call: suspend GomokuRoomRpcServiceCoroutineStub.(Long) -> R,
    ): R? {
        if (playerActorState.activeGameType != GameType.GameGomoku) {
            return null
        }
        val roomId = playerActorState.roomId ?: return null
        val roomNodeId = playerActorState.roomNodeId ?: return null
        return Cluster.callGomokuRoom(roomNodeId) { gomokuRoomStub -> gomokuRoomStub.call(roomId) }
    }

    /*
     功能：向当前五子棋房间服拉取房间聊天历史并将结果返回玩家。
     */
    suspend fun handleGomokuRoomChatHistory(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val chatHistoryResp = callCurrentGomokuRoom(playerActorState) { roomId ->
            gomokuRoomChatHistory(
                GomokuRoomChatHistoryAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom).build()
        playerService.postToClient(playerActorState, chatHistoryResp)
    }

    /*
     功能：将玩家的房间聊天消息转发至当前五子棋房间服并回传结果。
     */
    suspend fun handleGomokuRoomChatSend(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        val playerActorState = playerActor.state
        val chatSendResp = callCurrentGomokuRoom(playerActorState) { roomId ->
            gomokuRoomChatSend(
                GomokuRoomChatSendAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .setRequest(chatSendReq)
                    .build(),
            )
        }?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build()
        playerService.postToClient(playerActorState, chatSendResp)
    }

    /*
     功能：将玩家的求和请求转发至当前五子棋房间服并回传结果。
     */
    suspend fun handleGomokuDrawOffer(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val gomokuDrawOfferResp = callCurrentGomokuRoom(playerActorState) { roomId ->
            gomokuDrawOffer(
                GomokuRoomDrawOfferAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: GomokuDrawOfferResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        playerService.postToClient(playerActorState, gomokuDrawOfferResp)
    }

    /*
     功能：将玩家对求和提议的响应转发至当前五子棋房间服并回传结果。
     */
    suspend fun handleGomokuDrawRespond(playerActor: PlayerActor, gomokuDrawRespondReq: GomokuDrawRespondReq) {
        val playerActorState = playerActor.state
        val gomokuDrawRespondResp = callCurrentGomokuRoom(playerActorState) { roomId ->
            gomokuDrawRespond(
                GomokuRoomDrawRespondAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .setRequest(gomokuDrawRespondReq)
                    .build(),
            )
        }?.response ?: GomokuDrawRespondResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        playerService.postToClient(playerActorState, gomokuDrawRespondResp)
    }

    /*
     功能：将玩家的落子请求转发至当前五子棋房间服并回传结果。
     */
    suspend fun handleGomokuMove(playerActor: PlayerActor, gomokuMoveReq: GomokuMoveReq) {
        val playerActorState = playerActor.state
        val gomokuMoveResp = callCurrentGomokuRoom(playerActorState) { roomId ->
            gomokuMove(
                GomokuRoomMoveAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .setRequest(gomokuMoveReq)
                    .build(),
            )
        }?.response ?: GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        playerService.postToClient(playerActorState, gomokuMoveResp)
    }

    /*
     功能：将玩家的认输请求转发至当前五子棋房间服并回传结果。
     */
    suspend fun handleGomokuResign(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val gomokuResignResp = callCurrentGomokuRoom(playerActorState) { roomId ->
            gomokuResign(
                GomokuRoomResignAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: GomokuResignResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound).build()
        playerService.postToClient(playerActorState, gomokuResignResp)
    }
}
