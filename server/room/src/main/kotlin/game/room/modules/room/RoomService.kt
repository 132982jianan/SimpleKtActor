package game.room.modules.room

import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.RoomDrawOfferResp
import game.proto.RoomDrawRespondReq
import game.proto.RoomDrawRespondResp
import game.proto.RoomMoveReq
import game.proto.RoomMoveResp
import game.proto.RoomResignResp
import game.room.modules.room.manager.RoomActorManager
import game.room.modules.room.manager.RoomGameManager
import game.room.modules.room.model.RoomActorId
import game.room.modules.room.model.RoomActorState
import game.rpc.proto.RoomChatHistoryAnswer
import game.rpc.proto.RoomChatHistoryAsk
import game.rpc.proto.RoomChatSendAnswer
import game.rpc.proto.RoomChatSendAsk
import game.rpc.proto.RoomCreateAnswer
import game.rpc.proto.RoomCreateAsk
import game.rpc.proto.RoomDrawOfferAnswer
import game.rpc.proto.RoomDrawOfferAsk
import game.rpc.proto.RoomDrawRespondAnswer
import game.rpc.proto.RoomDrawRespondAsk
import game.rpc.proto.RoomMoveAnswer
import game.rpc.proto.RoomMoveAsk
import game.rpc.proto.RoomPlayerOfflineAnswer
import game.rpc.proto.RoomPlayerOfflineAsk
import game.rpc.proto.RoomPlayerReconnectAnswer
import game.rpc.proto.RoomPlayerReconnectAsk
import game.rpc.proto.RoomResignAnswer
import game.rpc.proto.RoomResignAsk

/*
 功能：Room 房间对局领域的唯一对外服务入口。
 */
object RoomService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val roomGameManager: RoomGameManager
        get() = SingletonFactory.getInst(RoomGameManager::class.java)

    // 房间 Actor 生命周期与 Protobuf 投递管理器
    private val roomActorManager: RoomActorManager
        get() = SingletonFactory.getInst(RoomActorManager::class.java)

    /*
     功能：创建纯内存五子棋对局房间。
     */
    suspend fun callRoomActorCreate(request: RoomCreateAsk): RoomCreateAnswer {
        return roomActorManager.callRoomActorCreate(request)
    }

    /*
     功能：处理玩家断线重连进入房间。
     */
    suspend fun callRoomActorPlayerReconnect(request: RoomPlayerReconnectAsk): RoomPlayerReconnectAnswer {
        return roomActorManager.callRoomActorPlayerReconnect(request)
    }

    /*
     功能：处理房间内玩家离线状态同步。
     */
    suspend fun callRoomActorPlayerOffline(request: RoomPlayerOfflineAsk): RoomPlayerOfflineAnswer {
        return roomActorManager.callRoomActorPlayerOffline(request)
    }

    /*
     功能：停服时关闭全部活跃房间 Actor。
     */
    suspend fun callAllRoomActorShutdown() {
        roomActorManager.callAllRoomActorShutdown()
    }

    /*
     功能：返回当前房间最近的聊天记录。
     */
    fun handleRoomChatHistory(state: RoomActorState): ChatHistoryResp {
        return roomGameManager.handleRoomChatHistory(state)
    }

    /*
     功能：校验房间成员和消息内容，保存房间聊天并推送双方。
     */
    fun handleRoomChatSend(
        state: RoomActorState,
        playerId: Long,
        request: ChatSendReq,
    ): ChatSendResp {
        return roomGameManager.handleRoomChatSend(state, playerId, request)
    }

    /*
     功能：记录求和方并通知对手处理求和。
     */
    fun handleRoomDrawOffer(state: RoomActorState, playerId: Long): RoomDrawOfferResp {
        return roomGameManager.handleRoomDrawOffer(state, playerId)
    }

    /*
     功能：处理对手的求和答复，同意时按和棋结算。
     */
    suspend fun handleRoomDrawRespond(
        actor: Actor<RoomActorId, RoomActorState>,
        playerId: Long,
        request: RoomDrawRespondReq,
    ): RoomDrawRespondResp {
        return roomGameManager.handleRoomDrawRespond(actor, playerId, request)
    }

    /*
     功能：校验轮次和落子位置，更新棋盘并检查终局。
     */
    suspend fun handleRoomMove(
        actor: Actor<RoomActorId, RoomActorState>,
        playerId: Long,
        request: RoomMoveReq,
    ): RoomMoveResp {
        return roomGameManager.handleRoomMove(actor, playerId, request)
    }

    /*
     功能：处理认输并按对手获胜结算对局。
     */
    suspend fun handleRoomResign(
        actor: Actor<RoomActorId, RoomActorState>,
        playerId: Long,
    ): RoomResignResp {
        return roomGameManager.handleRoomResign(actor, playerId)
    }

    /*
     功能：根据匹配结果初始化房间玩家、执棋颜色和棋盘。
     */
    suspend fun handleRoomCreate(
        actor: Actor<RoomActorId, RoomActorState>,
        req: RoomCreateAsk,
    ): RoomCreateAnswer {
        return roomGameManager.handleCreate(actor, req)
    }

    /*
     功能：标记房间玩家离线，保留棋盘并通知对手。
     */
    fun handleRoomPlayerOffline(
        actor: Actor<RoomActorId, RoomActorState>,
        req: RoomPlayerOfflineAsk,
    ): RoomPlayerOfflineAnswer {
        return roomGameManager.handleOffline(actor, req)
    }

    /*
     功能：更新玩家的 Game 节点，推送当前棋盘快照。
     */
    fun handleRoomPlayerReconnect(
        actor: Actor<RoomActorId, RoomActorState>,
        req: RoomPlayerReconnectAsk,
    ): RoomPlayerReconnectAnswer {
        return roomGameManager.handleReconnect(actor, req)
    }

    /*
     功能：关闭当前房间 Actor。
     */
    fun handleRoomShutdown(actor: Actor<RoomActorId, RoomActorState>) {
        actor.close()
    }

    /*
     功能：将读取房间聊天历史交给 RoomActor 串行处理。
     */
    suspend fun callRoomActorChatHistory(request: RoomChatHistoryAsk): RoomChatHistoryAnswer {
        return actorManagerService.callProto(RoomActorId(request.roomId), request)
            ?: RoomChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom))
                .build()
    }

    /*
     功能：将发送房间聊天消息交给 RoomActor 串行处理。
     */
    suspend fun callRoomActorChatSend(request: RoomChatSendAsk): RoomChatSendAnswer {
        return actorManagerService.callProto(RoomActorId(request.roomId), request)
            ?: RoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom))
                .build()
    }

    /*
     功能：将发起求和交给 RoomActor 串行处理。
     */
    suspend fun callRoomActorDrawOffer(request: RoomDrawOfferAsk): RoomDrawOfferAnswer {
        return actorManagerService.callProto(RoomActorId(request.roomId), request)
            ?: RoomDrawOfferAnswer.newBuilder()
                .setResponse(RoomDrawOfferResp.newBuilder().setCode(ErrorCode.RoomNotFound))
                .build()
    }

    /*
     功能：将回应求和交给 RoomActor 串行处理。
     */
    suspend fun callRoomActorDrawRespond(request: RoomDrawRespondAsk): RoomDrawRespondAnswer {
        return actorManagerService.callProto(RoomActorId(request.roomId), request)
            ?: RoomDrawRespondAnswer.newBuilder()
                .setResponse(RoomDrawRespondResp.newBuilder().setCode(ErrorCode.RoomNotFound))
                .build()
    }

    /*
     功能：将落子交给 RoomActor 串行处理。
     */
    suspend fun callRoomActorMove(request: RoomMoveAsk): RoomMoveAnswer {
        return actorManagerService.callProto(RoomActorId(request.roomId), request)
            ?: RoomMoveAnswer.newBuilder()
                .setResponse(RoomMoveResp.newBuilder().setCode(ErrorCode.RoomNotFound))
                .build()
    }

    /*
     功能：将认输交给 RoomActor 串行处理。
     */
    suspend fun callRoomActorResign(request: RoomResignAsk): RoomResignAnswer {
        return actorManagerService.callProto(RoomActorId(request.roomId), request)
            ?: RoomResignAnswer.newBuilder()
                .setResponse(RoomResignResp.newBuilder().setCode(ErrorCode.RoomNotFound))
                .build()
    }
}
