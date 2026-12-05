package game.center.modules.roommgr

import game.center.modules.roommgr.manager.RoomMgrActorManager
import game.center.modules.roommgr.model.RoomMgrActorId
import game.center.modules.roommgr.model.RoomMgrActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterRoomFinishedAnswer
import game.rpc.proto.CenterRoomFinishedAsk
import game.rpc.proto.RoomMgrQueryPlayerAnswer
import game.rpc.proto.RoomMgrQueryPlayerAsk
import game.rpc.proto.RoomMgrRegisterAnswer
import game.rpc.proto.RoomMgrRegisterAsk

/*
 功能：Center 全局纯内存房间路由领域的唯一对外服务入口（全 Protobuf 通信）。
 */
object RoomRouteService : IService {
    // 房间路由 Actor 管理器
    private val roomMgrActorManager: RoomMgrActorManager
        get() = SingletonFactory.getInst(RoomMgrActorManager::class.java)

    /*
     功能：登记新建对局房间的路由索引。
     */
    suspend fun callRoomManagerActorRegisterRoom(request: RoomMgrRegisterAsk): RoomMgrRegisterAnswer {
        return roomMgrActorManager.callRoomManagerActorRegisterRoom(request)
    }

    /*
     功能：终局清理房间路由索引。
     */
    suspend fun callRoomManagerActorFinishRoom(request: CenterRoomFinishedAsk): CenterRoomFinishedAnswer {
        return roomMgrActorManager.callRoomManagerActorFinishRoom(request)
    }

    /*
     功能：查询玩家是否处于未结束房间及其所在 Room 节点。
     */
    suspend fun callRoomManagerActorQueryPlayerRoom(request: RoomMgrQueryPlayerAsk): RoomMgrQueryPlayerAnswer {
        return roomMgrActorManager.callRoomManagerActorQueryPlayerRoom(request)
    }

    /*
     功能：登记房间与参赛玩家的路由，用于断线重连。
     */
    fun handleRoomRouteRegister(
        actor: Actor<RoomMgrActorId, RoomMgrActorState>,
        request: RoomMgrRegisterAsk,
        spawning: Boolean,
    ): RoomMgrRegisterAnswer {
        return roomMgrActorManager.handleRoomRouteRegister(actor, request, spawning)
    }

    /*
     功能：按玩家 ID 查询未结束对局的房间及 Room 节点。
     */
    fun handleRoomRouteQueryPlayer(
        actor: Actor<RoomMgrActorId, RoomMgrActorState>,
        request: RoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): RoomMgrQueryPlayerAnswer {
        return roomMgrActorManager.handleRoomRouteQueryPlayer(actor, request, spawning)
    }

    /*
     功能：清除已结束房间的玩家路由。
     */
    fun handleRoomRouteRemove(
        actor: Actor<RoomMgrActorId, RoomMgrActorState>,
        request: CenterRoomFinishedAsk,
        spawning: Boolean,
    ): CenterRoomFinishedAnswer {
        return roomMgrActorManager.handleRoomRouteRemove(actor, request, spawning)
    }
}
