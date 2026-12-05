package game.center.modules.mjroommgr

import game.center.modules.mjroommgr.manager.MjRoomMgrActorManager
import game.center.modules.mjroommgr.model.MjRoomMgrActorId
import game.center.modules.mjroommgr.model.MjRoomMgrActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterMjRoomFinishedAnswer
import game.rpc.proto.CenterMjRoomFinishedAsk
import game.rpc.proto.MjRoomMgrQueryPlayerAnswer
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import game.rpc.proto.MjRoomMgrRegisterAnswer
import game.rpc.proto.MjRoomMgrRegisterAsk

/*
 功能：Center 经典麻将房间路由领域的唯一对外服务入口。
 */
object MjRoomRouteService : IService {
    private val mjRoomMgrActorManager: MjRoomMgrActorManager
        get() = SingletonFactory.getInst(MjRoomMgrActorManager::class.java)

    /*
     功能：向 MjRoomMgrActor 投递登记麻将房间路由的请求。
     */
    suspend fun callMjRoomMgrActorRegisterRoom(request: MjRoomMgrRegisterAsk): MjRoomMgrRegisterAnswer {
        return mjRoomMgrActorManager.callMjRoomMgrActorRegisterRoom(request)
    }

    /*
     功能：向 MjRoomMgrActor 投递终局麻将房间路由清理请求。
     */
    suspend fun callMjRoomMgrActorFinishRoom(request: CenterMjRoomFinishedAsk): CenterMjRoomFinishedAnswer {
        return mjRoomMgrActorManager.callMjRoomMgrActorFinishRoom(request)
    }

    /*
     功能：向 MjRoomMgrActor 投递查询玩家当前所在麻将房间的请求。
     */
    suspend fun callMjRoomMgrActorQueryPlayerRoom(request: MjRoomMgrQueryPlayerAsk): MjRoomMgrQueryPlayerAnswer {
        return mjRoomMgrActorManager.callMjRoomMgrActorQueryPlayerRoom(request)
    }

    /*
     功能：在 MjRoomMgrActor 邮箱内登记麻将房间与四方玩家的路由映射。
     */
    fun handleMjRoomRouteRegister(
        actor: Actor<MjRoomMgrActorId, MjRoomMgrActorState>,
        request: MjRoomMgrRegisterAsk,
        spawning: Boolean,
    ): MjRoomMgrRegisterAnswer {
        return mjRoomMgrActorManager.handleMjRoomRouteRegister(actor, request, spawning)
    }

    /*
     功能：在 MjRoomMgrActor 邮箱内移除已终局麻将房间的玩家路由映射。
     */
    fun handleMjRoomRouteRemove(
        actor: Actor<MjRoomMgrActorId, MjRoomMgrActorState>,
        request: CenterMjRoomFinishedAsk,
        spawning: Boolean,
    ): CenterMjRoomFinishedAnswer {
        return mjRoomMgrActorManager.handleMjRoomRouteRemove(actor, request, spawning)
    }

    /*
     功能：在 MjRoomMgrActor 邮箱内查询玩家是否处于未结束的麻将房间中。
     */
    fun handleMjRoomRouteQueryPlayer(
        actor: Actor<MjRoomMgrActorId, MjRoomMgrActorState>,
        request: MjRoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): MjRoomMgrQueryPlayerAnswer {
        return mjRoomMgrActorManager.handleMjRoomRouteQueryPlayer(actor, request, spawning)
    }
}
