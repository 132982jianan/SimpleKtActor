package game.room.modules.gomoku.manager

import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.room.modules.gomoku.actor.GomokuRoomActorId
import game.rpc.proto.GomokuRoomCreateAnswer
import game.rpc.proto.GomokuRoomCreateAsk
import game.rpc.proto.GomokuRoomPlayerOfflineAnswer
import game.rpc.proto.GomokuRoomPlayerOfflineAsk
import game.rpc.proto.GomokuRoomPlayerReconnectAnswer
import game.rpc.proto.GomokuRoomPlayerReconnectAsk
import game.rpc.proto.GomokuRoomShutdownAsk

/*
 功能：GomokuRoomActor 生命周期与 100% Protobuf 邮箱投递管理器。
 */
object GomokuRoomActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    /*
     功能：直接透传 GomokuRoomCreateAsk Protobuf 创建新五子棋对局房间。
     */
    suspend fun callGomokuRoomActorCreate(gomokuRoomCreateAsk: GomokuRoomCreateAsk): GomokuRoomCreateAnswer {
        return actorManagerService.callProto(GomokuRoomActorId(gomokuRoomCreateAsk.roomId), gomokuRoomCreateAsk)
            ?: GomokuRoomCreateAnswer.newBuilder().setOk(false).setMessage("创建五子棋房间失败").build()
    }

    /*
     功能：直接透传 GomokuRoomPlayerReconnectAsk Protobuf 恢复五子棋房间连接。
     */
    suspend fun callGomokuRoomActorPlayerReconnect(gomokuRoomPlayerReconnectAsk: GomokuRoomPlayerReconnectAsk): GomokuRoomPlayerReconnectAnswer {
        return actorManagerService.callProto(GomokuRoomActorId(gomokuRoomPlayerReconnectAsk.roomId), gomokuRoomPlayerReconnectAsk)
            ?: GomokuRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.GomokuRoomNotFound).build()
    }

    /*
     功能：直接透传 GomokuRoomPlayerOfflineAsk Protobuf 标记五子棋房间内玩家离线。
     */
    suspend fun callGomokuRoomActorPlayerOffline(gomokuRoomPlayerOfflineAsk: GomokuRoomPlayerOfflineAsk): GomokuRoomPlayerOfflineAnswer {
        return actorManagerService.callProto(GomokuRoomActorId(gomokuRoomPlayerOfflineAsk.roomId), gomokuRoomPlayerOfflineAsk)
            ?: GomokuRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.GomokuRoomNotFound).build()
    }

    /*
     功能：停服时通过 Protobuf 广播关闭本节点全部 GomokuRoomActor。
     */
    suspend fun callAllGomokuRoomActorShutdown() {
        actorManagerService.finalizeProto(
            GomokuRoomActorId::class,
            GomokuRoomShutdownAsk.newBuilder().setReason("房间服停服维护").build(),
        )
    }
}
