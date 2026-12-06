package game.room.modules.gomoku

import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GomokuDrawOfferResp
import game.proto.GomokuDrawRespondReq
import game.proto.GomokuDrawRespondResp
import game.proto.GomokuMoveReq
import game.proto.GomokuMoveResp
import game.proto.GomokuResignResp
import game.room.modules.gomoku.manager.GomokuRoomActorManager
import game.room.modules.gomoku.manager.GomokuRoomGameManager
import game.room.modules.gomoku.model.GomokuRoomActorId
import game.room.modules.gomoku.model.GomokuRoomActorState
import game.rpc.proto.GomokuRoomChatHistoryAnswer
import game.rpc.proto.GomokuRoomChatHistoryAsk
import game.rpc.proto.GomokuRoomChatSendAnswer
import game.rpc.proto.GomokuRoomChatSendAsk
import game.rpc.proto.GomokuRoomCreateAnswer
import game.rpc.proto.GomokuRoomCreateAsk
import game.rpc.proto.GomokuRoomDrawOfferAnswer
import game.rpc.proto.GomokuRoomDrawOfferAsk
import game.rpc.proto.GomokuRoomDrawRespondAnswer
import game.rpc.proto.GomokuRoomDrawRespondAsk
import game.rpc.proto.GomokuRoomMoveAnswer
import game.rpc.proto.GomokuRoomMoveAsk
import game.rpc.proto.GomokuRoomPlayerOfflineAnswer
import game.rpc.proto.GomokuRoomPlayerOfflineAsk
import game.rpc.proto.GomokuRoomPlayerReconnectAnswer
import game.rpc.proto.GomokuRoomPlayerReconnectAsk
import game.rpc.proto.GomokuRoomResignAnswer
import game.rpc.proto.GomokuRoomResignAsk

/*
 功能：Room 节点五子棋对局领域的唯一对外服务入口。
 */
object GomokuRoomService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val gomokuRoomGameManager: GomokuRoomGameManager
        get() = SingletonFactory.getInst(GomokuRoomGameManager::class.java)

    private val gomokuRoomActorManager: GomokuRoomActorManager
        get() = SingletonFactory.getInst(GomokuRoomActorManager::class.java)

    /*
     功能：创建纯内存五子棋对局房间。
     */
    suspend fun callGomokuRoomActorCreate(request: GomokuRoomCreateAsk): GomokuRoomCreateAnswer {
        return gomokuRoomActorManager.callGomokuRoomActorCreate(request)
    }

    /*
     功能：处理五子棋玩家断线重连进入房间。
     */
    suspend fun callGomokuRoomActorPlayerReconnect(request: GomokuRoomPlayerReconnectAsk): GomokuRoomPlayerReconnectAnswer {
        return gomokuRoomActorManager.callGomokuRoomActorPlayerReconnect(request)
    }

    /*
     功能：处理五子棋房间内玩家离线状态同步。
     */
    suspend fun callGomokuRoomActorPlayerOffline(request: GomokuRoomPlayerOfflineAsk): GomokuRoomPlayerOfflineAnswer {
        return gomokuRoomActorManager.callGomokuRoomActorPlayerOffline(request)
    }

    /*
     功能：停服时关闭全部活跃五子棋房间 Actor。
     */
    suspend fun callAllGomokuRoomActorShutdown() {
        gomokuRoomActorManager.callAllGomokuRoomActorShutdown()
    }

    /*
     功能：返回当前五子棋房间最近的聊天记录。
     */
    fun handleGomokuRoomChatHistory(state: GomokuRoomActorState): ChatHistoryResp {
        return gomokuRoomGameManager.handleGomokuRoomChatHistory(state)
    }

    /*
     功能：校验房间成员和消息内容，保存五子棋房间聊天并推送双方。
     */
    fun handleGomokuRoomChatSend(
        state: GomokuRoomActorState,
        playerId: Long,
        request: ChatSendReq,
    ): ChatSendResp {
        return gomokuRoomGameManager.handleGomokuRoomChatSend(state, playerId, request)
    }

    /*
     功能：记录求和方并通知对手处理求和。
     */
    fun handleGomokuDrawOffer(state: GomokuRoomActorState, playerId: Long): GomokuDrawOfferResp {
        return gomokuRoomGameManager.handleGomokuDrawOffer(state, playerId)
    }

    /*
     功能：处理对手的求和答复，同意时按和棋结算。
     */
    suspend fun handleGomokuDrawRespond(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        playerId: Long,
        request: GomokuDrawRespondReq,
    ): GomokuDrawRespondResp {
        return gomokuRoomGameManager.handleGomokuDrawRespond(actor, playerId, request)
    }

    /*
     功能：校验轮次和落子位置，更新棋盘并检查终局。
     */
    suspend fun handleGomokuMove(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        playerId: Long,
        request: GomokuMoveReq,
    ): GomokuMoveResp {
        return gomokuRoomGameManager.handleGomokuMove(actor, playerId, request)
    }

    /*
     功能：处理认输并按对手获胜结算对局。
     */
    suspend fun handleGomokuResign(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        playerId: Long,
    ): GomokuResignResp {
        return gomokuRoomGameManager.handleGomokuResign(actor, playerId)
    }

    /*
     功能：根据匹配结果初始化五子棋房间玩家、执棋颜色和棋盘。
     */
    suspend fun handleGomokuRoomCreate(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        req: GomokuRoomCreateAsk,
    ): GomokuRoomCreateAnswer {
        return gomokuRoomGameManager.handleCreate(actor, req)
    }

    /*
     功能：标记五子棋房间玩家离线，保留棋盘并通知对手。
     */
    fun handleGomokuRoomPlayerOffline(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        req: GomokuRoomPlayerOfflineAsk,
    ): GomokuRoomPlayerOfflineAnswer {
        return gomokuRoomGameManager.handleOffline(actor, req)
    }

    /*
     功能：更新玩家的 Game 节点，推送当前棋盘快照。
     */
    fun handleGomokuRoomPlayerReconnect(
        actor: Actor<GomokuRoomActorId, GomokuRoomActorState>,
        req: GomokuRoomPlayerReconnectAsk,
    ): GomokuRoomPlayerReconnectAnswer {
        return gomokuRoomGameManager.handleReconnect(actor, req)
    }

    /*
     功能：关闭当前五子棋房间 Actor。
     */
    fun handleGomokuRoomShutdown(actor: Actor<GomokuRoomActorId, GomokuRoomActorState>) {
        actor.close()
    }

    /*
     功能：将读取五子棋房间聊天历史交给 GomokuRoomActor 串行处理。
     */
    suspend fun callGomokuRoomActorChatHistory(request: GomokuRoomChatHistoryAsk): GomokuRoomChatHistoryAnswer {
        return actorManagerService.callProto(GomokuRoomActorId(request.roomId), request)
            ?: GomokuRoomChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom))
                .build()
    }

    /*
     功能：将发送五子棋房间聊天消息交给 GomokuRoomActor 串行处理。
     */
    suspend fun callGomokuRoomActorChatSend(request: GomokuRoomChatSendAsk): GomokuRoomChatSendAnswer {
        return actorManagerService.callProto(GomokuRoomActorId(request.roomId), request)
            ?: GomokuRoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom))
                .build()
    }

    /*
     功能：将发起求和交给 GomokuRoomActor 串行处理。
     */
    suspend fun callGomokuRoomActorDrawOffer(request: GomokuRoomDrawOfferAsk): GomokuRoomDrawOfferAnswer {
        return actorManagerService.callProto(GomokuRoomActorId(request.roomId), request)
            ?: GomokuRoomDrawOfferAnswer.newBuilder()
                .setResponse(GomokuDrawOfferResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound))
                .build()
    }

    /*
     功能：将回应求和交给 GomokuRoomActor 串行处理。
     */
    suspend fun callGomokuRoomActorDrawRespond(request: GomokuRoomDrawRespondAsk): GomokuRoomDrawRespondAnswer {
        return actorManagerService.callProto(GomokuRoomActorId(request.roomId), request)
            ?: GomokuRoomDrawRespondAnswer.newBuilder()
                .setResponse(GomokuDrawRespondResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound))
                .build()
    }

    /*
     功能：将落子交给 GomokuRoomActor 串行处理。
     */
    suspend fun callGomokuRoomActorMove(request: GomokuRoomMoveAsk): GomokuRoomMoveAnswer {
        return actorManagerService.callProto(GomokuRoomActorId(request.roomId), request)
            ?: GomokuRoomMoveAnswer.newBuilder()
                .setResponse(GomokuMoveResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound))
                .build()
    }

    /*
     功能：将认输交给 GomokuRoomActor 串行处理。
     */
    suspend fun callGomokuRoomActorResign(request: GomokuRoomResignAsk): GomokuRoomResignAnswer {
        return actorManagerService.callProto(GomokuRoomActorId(request.roomId), request)
            ?: GomokuRoomResignAnswer.newBuilder()
                .setResponse(GomokuResignResp.newBuilder().setCode(ErrorCode.GomokuRoomNotFound))
                .build()
    }
}
