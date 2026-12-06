package game.center.modules.gomokuroommgr

import game.center.modules.gomokuroommgr.manager.GomokuRoomMgrActorManager
import game.center.modules.gomokuroommgr.model.GomokuRoomMgrActorId
import game.center.modules.gomokuroommgr.model.GomokuRoomMgrActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterGomokuRoomFinishedAnswer
import game.rpc.proto.CenterGomokuRoomFinishedAsk
import game.rpc.proto.GomokuRoomMgrQueryPlayerAnswer
import game.rpc.proto.GomokuRoomMgrQueryPlayerAsk
import game.rpc.proto.GomokuRoomMgrRegisterAnswer
import game.rpc.proto.GomokuRoomMgrRegisterAsk

/*
 功能：Center 五子棋纯内存房间路由领域的唯一对外服务入口（全 Protobuf 通信）。
 */
object GomokuRoomRouteService : IService {
    private val gomokuRoomMgrActorManager: GomokuRoomMgrActorManager
        get() = SingletonFactory.getInst(GomokuRoomMgrActorManager::class.java)

    /*
     功能：登记新建五子棋对局房间的路由索引。
     */
    suspend fun callGomokuRoomMgrActorRegisterRoom(request: GomokuRoomMgrRegisterAsk): GomokuRoomMgrRegisterAnswer {
        return gomokuRoomMgrActorManager.callGomokuRoomMgrActorRegisterRoom(request)
    }

    /*
     功能：终局清理五子棋房间路由索引。
     */
    suspend fun callGomokuRoomMgrActorFinishRoom(request: CenterGomokuRoomFinishedAsk): CenterGomokuRoomFinishedAnswer {
        return gomokuRoomMgrActorManager.callGomokuRoomMgrActorFinishRoom(request)
    }

    /*
     功能：查询玩家是否处于未结束五子棋房间及其所在 Room 节点。
     */
    suspend fun callGomokuRoomMgrActorQueryPlayerRoom(request: GomokuRoomMgrQueryPlayerAsk): GomokuRoomMgrQueryPlayerAnswer {
        return gomokuRoomMgrActorManager.callGomokuRoomMgrActorQueryPlayerRoom(request)
    }

    /*
     功能：登记五子棋房间与参赛玩家的路由，用于断线重连。
     */
    fun handleGomokuRoomRouteRegister(
        actor: Actor<GomokuRoomMgrActorId, GomokuRoomMgrActorState>,
        request: GomokuRoomMgrRegisterAsk,
        spawning: Boolean,
    ): GomokuRoomMgrRegisterAnswer {
        return gomokuRoomMgrActorManager.handleGomokuRoomRouteRegister(actor, request, spawning)
    }

    /*
     功能：按玩家 ID 查询未结束五子棋对局的房间及 Room 节点。
     */
    fun handleGomokuRoomRouteQueryPlayer(
        actor: Actor<GomokuRoomMgrActorId, GomokuRoomMgrActorState>,
        request: GomokuRoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): GomokuRoomMgrQueryPlayerAnswer {
        return gomokuRoomMgrActorManager.handleGomokuRoomRouteQueryPlayer(actor, request, spawning)
    }

    /*
     功能：清除已结束五子棋房间的玩家路由。
     */
    fun handleGomokuRoomRouteRemove(
        actor: Actor<GomokuRoomMgrActorId, GomokuRoomMgrActorState>,
        request: CenterGomokuRoomFinishedAsk,
        spawning: Boolean,
    ): CenterGomokuRoomFinishedAnswer {
        return gomokuRoomMgrActorManager.handleGomokuRoomRouteRemove(actor, request, spawning)
    }
}
