package game.center.modules.gomokuroommgr.manager

import game.center.modules.gomokuroommgr.model.GomokuRoomMgrActorId
import game.center.modules.gomokuroommgr.model.GomokuRoomMgrActorState
import game.center.modules.gomokuroommgr.model.GomokuRoomRouteInfo
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.nacos.NodeId
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterGomokuRoomFinishedAnswer
import game.rpc.proto.CenterGomokuRoomFinishedAsk
import game.rpc.proto.GomokuRoomMgrQueryPlayerAnswer
import game.rpc.proto.GomokuRoomMgrQueryPlayerAsk
import game.rpc.proto.GomokuRoomMgrRegisterAnswer
import game.rpc.proto.GomokuRoomMgrRegisterAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：GomokuRoomMgrActor 生命周期与 100% Protobuf 五子棋房间路由索引管理器。
 */
object GomokuRoomMgrActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    /*
     功能：取得 Actor 的当前状态，首次投递时初始化状态。
     */
    private fun getOrCreateState(actor: Actor<GomokuRoomMgrActorId, GomokuRoomMgrActorState>, spawning: Boolean): GomokuRoomMgrActorState {
        if (spawning || !actor.hasState()) {
            actor.state = GomokuRoomMgrActorState()
        }
        return actor.state
    }

    /*
     功能：登记五子棋房间与参赛玩家的路由，用于断线重连。
     */
    fun handleGomokuRoomRouteRegister(
        actor: Actor<GomokuRoomMgrActorId, GomokuRoomMgrActorState>,
        request: GomokuRoomMgrRegisterAsk,
        spawning: Boolean,
    ): GomokuRoomMgrRegisterAnswer {
        val state = getOrCreateState(actor, spawning)
        val roomRoute = GomokuRoomRouteInfo(request.roomId, NodeId(request.roomNodeId), request.playerIdsList)
        state.roomId2RoomRouteInfoMap[request.roomId] = roomRoute
        for (playerId in request.playerIdsList) {
            state.playerId2RoomIdMap[playerId] = request.roomId
        }
        logger.info { "登记五子棋房间路由: roomId=${request.roomId}, roomNode=${request.roomNodeId}, players=${request.playerIdsList}" }
        return GomokuRoomMgrRegisterAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：清除已结束五子棋房间的玩家路由。
     */
    fun handleGomokuRoomRouteRemove(
        actor: Actor<GomokuRoomMgrActorId, GomokuRoomMgrActorState>,
        request: CenterGomokuRoomFinishedAsk,
        spawning: Boolean,
    ): CenterGomokuRoomFinishedAnswer {
        val state = getOrCreateState(actor, spawning)
        val removedRoomRoute = state.roomId2RoomRouteInfoMap.remove(request.roomId)
        val playerIdsToRemove = removedRoomRoute?.playerIds ?: request.playerIdsList
        for (playerId in playerIdsToRemove) {
            if (state.playerId2RoomIdMap[playerId] == request.roomId) {
                state.playerId2RoomIdMap.remove(playerId)
            }
        }
        logger.info { "清理终局五子棋房间路由: roomId=${request.roomId}, players=$playerIdsToRemove" }
        return CenterGomokuRoomFinishedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：按玩家 ID 查询未结束五子棋对局的房间及 Room 节点。
     */
    fun handleGomokuRoomRouteQueryPlayer(
        actor: Actor<GomokuRoomMgrActorId, GomokuRoomMgrActorState>,
        request: GomokuRoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): GomokuRoomMgrQueryPlayerAnswer {
        val state = getOrCreateState(actor, spawning)
        val roomId = state.playerId2RoomIdMap[request.playerId]
        val roomRoute = if (roomId != null) {
            state.roomId2RoomRouteInfoMap[roomId]
        } else {
            null
        }
        return if (roomRoute == null) {
            GomokuRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
        } else {
            GomokuRoomMgrQueryPlayerAnswer.newBuilder()
                .setInRoom(true)
                .setRoomId(roomRoute.roomId)
                .setRoomNodeId(roomRoute.roomNodeId.id)
                .build()
        }
    }

    /*
     功能：使用 Protobuf 登记新建五子棋对局房间路由。
     */
    suspend fun callGomokuRoomMgrActorRegisterRoom(request: GomokuRoomMgrRegisterAsk): GomokuRoomMgrRegisterAnswer {
        return actorManagerService.callProto(GomokuRoomMgrActorId, request)
            ?: GomokuRoomMgrRegisterAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：使用 Protobuf 清理终局五子棋房间路由。
     */
    suspend fun callGomokuRoomMgrActorFinishRoom(request: CenterGomokuRoomFinishedAsk): CenterGomokuRoomFinishedAnswer {
        return actorManagerService.callProto(GomokuRoomMgrActorId, request)
            ?: CenterGomokuRoomFinishedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：使用 Protobuf 查询玩家当前活跃五子棋房间路由。
     */
    suspend fun callGomokuRoomMgrActorQueryPlayerRoom(request: GomokuRoomMgrQueryPlayerAsk): GomokuRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(GomokuRoomMgrActorId, request)
            ?: GomokuRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }
}
