package game.room.modules.ddz.manager

import game.room.modules.ddz.actor.DdzRoomActor
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.room.modules.ddz.actor.DdzRoomActorId
import game.rpc.proto.DdzRoomCreateAnswer
import game.rpc.proto.DdzRoomCreateAsk
import game.rpc.proto.DdzRoomPlayerOfflineAnswer
import game.rpc.proto.DdzRoomPlayerOfflineAsk
import game.rpc.proto.DdzRoomPlayerReconnectAnswer
import game.rpc.proto.DdzRoomPlayerReconnectAsk
import game.rpc.proto.DdzRoomShutdownAsk
import game.rpc.proto.DdzRoomTurnTimeoutAsk

/*
 功能：DdzRoomActor 生命周期与全 Protobuf 邮箱投递管理器。
 */
object DdzRoomActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    /*
     功能：透传 DdzRoomCreateAsk 创建纯内存三人斗地主房间。
     */
    suspend fun callDdzRoomActorCreate(ddzRoomCreateAsk: DdzRoomCreateAsk): DdzRoomCreateAnswer {
        return actorManagerService.callProto(DdzRoomActorId(ddzRoomCreateAsk.roomId), ddzRoomCreateAsk)
            ?: DdzRoomCreateAnswer.newBuilder().setOk(false).setMessage("创建斗地主房间失败").build()
    }

    /*
     功能：透传 DdzRoomPlayerReconnectAsk 恢复斗地主房间连接。
     */
    suspend fun callDdzRoomActorPlayerReconnect(ddzRoomPlayerReconnectAsk: DdzRoomPlayerReconnectAsk): DdzRoomPlayerReconnectAnswer {
        return actorManagerService.callProto(DdzRoomActorId(ddzRoomPlayerReconnectAsk.roomId), ddzRoomPlayerReconnectAsk)
            ?: DdzRoomPlayerReconnectAnswer.newBuilder().setOk(false).setCode(ErrorCode.DdzRoomNotFound).build()
    }

    /*
     功能：透传 DdzRoomPlayerOfflineAsk 标记玩家离线并触发托管。
     */
    suspend fun callDdzRoomActorPlayerOffline(ddzRoomPlayerOfflineAsk: DdzRoomPlayerOfflineAsk): DdzRoomPlayerOfflineAnswer {
        return actorManagerService.callProto(DdzRoomActorId(ddzRoomPlayerOfflineAsk.roomId), ddzRoomPlayerOfflineAsk)
            ?: DdzRoomPlayerOfflineAnswer.newBuilder().setOk(false).setCode(ErrorCode.DdzRoomNotFound).build()
    }

    /*
     功能：异步投递轮次超时/托管自动代打消息至指定 DdzRoomActor。
     */
    fun postDdzRoomActorTurnTimeout(roomId: Long, turnSeq: Int) {
        actorManagerService.postProto(
            DdzRoomActorId(roomId),
            DdzRoomTurnTimeoutAsk.newBuilder()
                .setRoomId(roomId)
                .setTurnSeq(turnSeq)
                .build(),
        )
    }

    /*
     功能：停服时通过 Protobuf 广播关闭本节点全部 DdzRoomActor。
     */
    suspend fun callAllDdzRoomActorShutdown() {
        actorManagerService.finalizeProto(
            DdzRoomActorId::class,
            DdzRoomShutdownAsk.newBuilder().setReason("房间服停服维护").build(),
        )
    }
}
