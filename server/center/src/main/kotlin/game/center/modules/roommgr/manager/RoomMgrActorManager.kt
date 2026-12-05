package game.center.modules.roommgr.manager

import game.center.modules.roommgr.model.RoomMgrActorId
import game.center.modules.roommgr.model.RoomMgrActorState
import game.center.modules.roommgr.model.RoomRouteInfo
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.nacos.NodeId
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterRoomFinishedAnswer
import game.rpc.proto.CenterRoomFinishedAsk
import game.rpc.proto.RoomMgrQueryPlayerAnswer
import game.rpc.proto.RoomMgrQueryPlayerAsk
import game.rpc.proto.RoomMgrRegisterAnswer
import game.rpc.proto.RoomMgrRegisterAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：RoomMgrActor 生命周期与 100% Protobuf 房间路由索引管理器。
 */
object RoomMgrActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    /*
     功能：取得 Actor 的当前状态，首次投递时初始化状态。
     */
    private fun getOrCreateState(actor: Actor<RoomMgrActorId, RoomMgrActorState>, spawning: Boolean): RoomMgrActorState {
        if (spawning || !actor.hasState()) {
            actor.state = RoomMgrActorState()
        }
        return actor.state
    }

    /*
     功能：登记房间与参赛玩家的路由，用于断线重连。
     */
    fun handleRoomRouteRegister(
        actor: Actor<RoomMgrActorId, RoomMgrActorState>,
        request: RoomMgrRegisterAsk,
        spawning: Boolean,
    ): RoomMgrRegisterAnswer {
        val state = getOrCreateState(actor, spawning)
        val roomRoute = RoomRouteInfo(request.roomId, NodeId(request.roomNodeId), request.playerIdsList)
        state.roomId2RoomRouteInfoMap[request.roomId] = roomRoute
        for (playerId in request.playerIdsList) {
            state.playerId2RoomIdMap[playerId] = request.roomId
        }
        logger.info { "登记房间路由: roomId=${request.roomId}, roomNode=${request.roomNodeId}, players=${request.playerIdsList}" }
        return RoomMgrRegisterAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：清除已结束房间的玩家路由。
     */
    fun handleRoomRouteRemove(
        actor: Actor<RoomMgrActorId, RoomMgrActorState>,
        request: CenterRoomFinishedAsk,
        spawning: Boolean,
    ): CenterRoomFinishedAnswer {
        val state = getOrCreateState(actor, spawning)
        val removedRoomRoute = state.roomId2RoomRouteInfoMap.remove(request.roomId)
        val playerIdsToRemove = removedRoomRoute?.playerIds ?: request.playerIdsList
        for (playerId in playerIdsToRemove) {
            if (state.playerId2RoomIdMap[playerId] == request.roomId) {
                state.playerId2RoomIdMap.remove(playerId)
            }
        }
        logger.info { "清理终局房间路由: roomId=${request.roomId}, players=$playerIdsToRemove" }
        return CenterRoomFinishedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：按玩家 ID 查询未结束对局的房间及 Room 节点。
     */
    fun handleRoomRouteQueryPlayer(
        actor: Actor<RoomMgrActorId, RoomMgrActorState>,
        request: RoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): RoomMgrQueryPlayerAnswer {
        val state = getOrCreateState(actor, spawning)
        val roomId = state.playerId2RoomIdMap[request.playerId]
        val roomRoute = if (roomId != null) {
            state.roomId2RoomRouteInfoMap[roomId]
        } else {
            null
        }
        return if (roomRoute == null) {
            RoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
        } else {
            RoomMgrQueryPlayerAnswer.newBuilder()
                .setInRoom(true)
                .setRoomId(roomRoute.roomId)
                .setRoomNodeId(roomRoute.roomNodeId.id)
                .build()
        }
    }

    /*
     功能：使用 Protobuf 登记新建对局房间路由。
     */
    suspend fun callRoomManagerActorRegisterRoom(request: RoomMgrRegisterAsk): RoomMgrRegisterAnswer {
        return actorManagerService.callProto(RoomMgrActorId, request)
            ?: RoomMgrRegisterAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：使用 Protobuf 清理终局房间路由。
     */
    suspend fun callRoomManagerActorFinishRoom(request: CenterRoomFinishedAsk): CenterRoomFinishedAnswer {
        return actorManagerService.callProto(RoomMgrActorId, request)
            ?: CenterRoomFinishedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：使用 Protobuf 查询玩家当前活跃房间路由。
     */
    suspend fun callRoomManagerActorQueryPlayerRoom(request: RoomMgrQueryPlayerAsk): RoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(RoomMgrActorId, request)
            ?: RoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }
}
