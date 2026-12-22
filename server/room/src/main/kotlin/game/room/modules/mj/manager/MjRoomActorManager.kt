package game.room.modules.mj.manager

import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.room.modules.mj.actor.MjRoomActorId
import game.rpc.proto.MjRoomCreateAnswer
import game.rpc.proto.MjRoomCreateAsk
import game.rpc.proto.MjRoomPlayerOfflineAnswer
import game.rpc.proto.MjRoomPlayerOfflineAsk
import game.rpc.proto.MjRoomPlayerReconnectAnswer
import game.rpc.proto.MjRoomPlayerReconnectAsk
import game.rpc.proto.MjRoomShutdownAsk
import game.rpc.proto.MjRoomTurnTimeoutAsk

/*
 功能：MjRoomActor 生命周期与全 Protobuf 邮箱投递管理器。
 */
object MjRoomActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    /*
     功能：透传 MjRoomCreateAsk 创建纯内存四人麻将房间。
     */
    suspend fun callMjRoomActorCreate(mjRoomCreateAsk: MjRoomCreateAsk): MjRoomCreateAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomCreateAsk.roomId), mjRoomCreateAsk)
            ?: MjRoomCreateAnswer.newBuilder().setOk(false).setMessage("创建麻将房间失败").build()
    }

    /*
     功能：透传 MjRoomPlayerReconnectAsk 恢复麻将房间连接。
     */
    suspend fun callMjRoomActorPlayerReconnect(mjRoomPlayerReconnectAsk: MjRoomPlayerReconnectAsk): MjRoomPlayerReconnectAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomPlayerReconnectAsk.roomId), mjRoomPlayerReconnectAsk)
            ?: MjRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.MjRoomNotFound).build()
    }

    /*
     功能：透传 MjRoomPlayerOfflineAsk 标记玩家离线并触发托管。
     */
    suspend fun callMjRoomActorPlayerOffline(mjRoomPlayerOfflineAsk: MjRoomPlayerOfflineAsk): MjRoomPlayerOfflineAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomPlayerOfflineAsk.roomId), mjRoomPlayerOfflineAsk)
            ?: MjRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.MjRoomNotFound).build()
    }

    /*
     功能：异步投递轮次或响应窗口超时与托管代打消息至指定 MjRoomActor。
     */
    fun postMjRoomActorTurnTimeout(roomId: Long, turnSeq: Int) {
        actorManagerService.postProto(
            MjRoomActorId(roomId),
            MjRoomTurnTimeoutAsk.newBuilder()
                .setRoomId(roomId)
                .setTurnSeq(turnSeq)
                .build(),
        )
    }

    /*
     功能：停服时通过 Protobuf 广播关闭本节点全部 MjRoomActor。
     */
    suspend fun callAllMjRoomActorShutdown() {
        actorManagerService.finalizeProto(
            MjRoomActorId::class,
            MjRoomShutdownAsk.newBuilder().setReason("房间服停服维护").build(),
        )
    }
}
