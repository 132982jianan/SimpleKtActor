package game.center.modules.ddzroommgr

import game.center.modules.ddzroommgr.manager.DdzRoomMgrActorManager
import game.center.modules.ddzroommgr.model.DdzRoomMgrActorId
import game.center.modules.ddzroommgr.model.DdzRoomMgrActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterDdzRoomFinishedAnswer
import game.rpc.proto.CenterDdzRoomFinishedAsk
import game.rpc.proto.DdzRoomMgrQueryPlayerAnswer
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.DdzRoomMgrRegisterAnswer
import game.rpc.proto.DdzRoomMgrRegisterAsk

/*
 功能：Center 斗地主房间路由领域的唯一对外服务入口。
 */
object DdzRoomRouteService : IService {
    private val ddzRoomMgrActorManager: DdzRoomMgrActorManager
        get() = SingletonFactory.getInst(DdzRoomMgrActorManager::class.java)

    /*
     功能：向 DdzRoomMgrActor 投递登记斗地主房间路由的请求。
     */
    suspend fun callDdzRoomMgrActorRegisterRoom(request: DdzRoomMgrRegisterAsk): DdzRoomMgrRegisterAnswer {
        return ddzRoomMgrActorManager.callDdzRoomMgrActorRegisterRoom(request)
    }

    /*
     功能：向 DdzRoomMgrActor 投递终局斗地主房间路由清理请求。
     */
    suspend fun callDdzRoomMgrActorFinishRoom(request: CenterDdzRoomFinishedAsk): CenterDdzRoomFinishedAnswer {
        return ddzRoomMgrActorManager.callDdzRoomMgrActorFinishRoom(request)
    }

    /*
     功能：向 DdzRoomMgrActor 投递查询玩家当前所在斗地主房间的请求。
     */
    suspend fun callDdzRoomMgrActorQueryPlayerRoom(request: DdzRoomMgrQueryPlayerAsk): DdzRoomMgrQueryPlayerAnswer {
        return ddzRoomMgrActorManager.callDdzRoomMgrActorQueryPlayerRoom(request)
    }

    /*
     功能：在 DdzRoomMgrActor 邮箱内登记斗地主房间与三方玩家的路由映射。
     */
    fun handleDdzRoomRouteRegister(
        actor: Actor<DdzRoomMgrActorId, DdzRoomMgrActorState>,
        request: DdzRoomMgrRegisterAsk,
        spawning: Boolean,
    ): DdzRoomMgrRegisterAnswer {
        return ddzRoomMgrActorManager.handleDdzRoomRouteRegister(actor, request, spawning)
    }

    /*
     功能：在 DdzRoomMgrActor 邮箱内移除已终局斗地主房间的玩家路由映射。
     */
    fun handleDdzRoomRouteRemove(
        actor: Actor<DdzRoomMgrActorId, DdzRoomMgrActorState>,
        request: CenterDdzRoomFinishedAsk,
        spawning: Boolean,
    ): CenterDdzRoomFinishedAnswer {
        return ddzRoomMgrActorManager.handleDdzRoomRouteRemove(actor, request, spawning)
    }

    /*
     功能：在 DdzRoomMgrActor 邮箱内查询玩家是否处于未结束的斗地主房间中。
     */
    fun handleDdzRoomRouteQueryPlayer(
        actor: Actor<DdzRoomMgrActorId, DdzRoomMgrActorState>,
        request: DdzRoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): DdzRoomMgrQueryPlayerAnswer {
        return ddzRoomMgrActorManager.handleDdzRoomRouteQueryPlayer(actor, request, spawning)
    }
}
