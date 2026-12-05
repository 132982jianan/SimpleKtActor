package game.room.modules.room.manager

import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.room.modules.room.model.RoomActorId
import game.rpc.proto.RoomCreateAnswer
import game.rpc.proto.RoomCreateAsk
import game.rpc.proto.RoomPlayerOfflineAnswer
import game.rpc.proto.RoomPlayerOfflineAsk
import game.rpc.proto.RoomPlayerReconnectAnswer
import game.rpc.proto.RoomPlayerReconnectAsk
import game.rpc.proto.RoomShutdownAsk

/*
 功能：RoomActor 生命周期与 100% Protobuf 邮箱投递管理器。
 */
object RoomActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    /*
     功能：直接透传 RoomCreateAsk Protobuf 创建新对局房间。
     */
    suspend fun callRoomActorCreate(request: RoomCreateAsk): RoomCreateAnswer {
        return actorManagerService.callProto(RoomActorId(request.roomId), request)
            ?: RoomCreateAnswer.newBuilder().setOk(false).setMessage("创建房间失败").build()
    }

    /*
     功能：直接透传 RoomPlayerReconnectAsk Protobuf 恢复房间连接。
     */
    suspend fun callRoomActorPlayerReconnect(request: RoomPlayerReconnectAsk): RoomPlayerReconnectAnswer {
        return actorManagerService.callProto(RoomActorId(request.roomId), request)
            ?: RoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.RoomNotFound).build()
    }

    /*
     功能：直接透传 RoomPlayerOfflineAsk Protobuf 标记房间内玩家离线。
     */
    suspend fun callRoomActorPlayerOffline(request: RoomPlayerOfflineAsk): RoomPlayerOfflineAnswer {
        return actorManagerService.callProto(RoomActorId(request.roomId), request)
            ?: RoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.RoomNotFound).build()
    }

    /*
     功能：停服时通过 Protobuf 广播关闭本节点全部 RoomActor。
     */
    suspend fun callAllRoomActorShutdown() {
        actorManagerService.finalizeProto(
            RoomActorId::class,
            RoomShutdownAsk.newBuilder().setReason("房间服停服维护").build(),
        )
    }
}
