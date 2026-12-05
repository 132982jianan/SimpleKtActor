package game.center.modules.ddzroommgr.manager

import game.center.modules.ddzroommgr.model.DdzRoomMgrActorId
import game.center.modules.ddzroommgr.model.DdzRoomMgrActorState
import game.center.modules.ddzroommgr.model.DdzRoomRouteInfo
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.nacos.NodeId
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterDdzRoomFinishedAnswer
import game.rpc.proto.CenterDdzRoomFinishedAsk
import game.rpc.proto.DdzRoomMgrQueryPlayerAnswer
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.DdzRoomMgrRegisterAnswer
import game.rpc.proto.DdzRoomMgrRegisterAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：DdzRoomMgrActor 生命周期与纯内存斗地主房间路由索引管理器。
 */
object DdzRoomMgrActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val logger = KotlinLogging.logger {}

    private fun getOrCreateState(
        actor: Actor<DdzRoomMgrActorId, DdzRoomMgrActorState>,
        spawning: Boolean,
    ): DdzRoomMgrActorState {
        if (spawning || !actor.hasState()) {
            actor.state = DdzRoomMgrActorState()
        }
        return actor.state
    }

    /*
     功能：登记斗地主房间与三方玩家路由索引。
     */
    fun handleDdzRoomRouteRegister(
        actor: Actor<DdzRoomMgrActorId, DdzRoomMgrActorState>,
        request: DdzRoomMgrRegisterAsk,
        spawning: Boolean,
    ): DdzRoomMgrRegisterAnswer {
        val state = getOrCreateState(actor, spawning)
        val route = DdzRoomRouteInfo(
            roomId = request.roomId,
            roomNodeId = NodeId(request.roomNodeId),
            tierId = request.tierId,
            playerIds = request.playerIdsList,
        )
        state.roomId2DdzRoomRouteMap[request.roomId] = route
        for (playerId in request.playerIdsList) {
            state.playerId2DdzRoomIdMap[playerId] = request.roomId
        }
        logger.info {
            "登记斗地主房间路由: roomId=${request.roomId}, tierId=${request.tierId}, roomNode=${request.roomNodeId}, players=${request.playerIdsList}"
        }
        return DdzRoomMgrRegisterAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：清理已终局斗地主房间的玩家路由索引。
     */
    fun handleDdzRoomRouteRemove(
        actor: Actor<DdzRoomMgrActorId, DdzRoomMgrActorState>,
        request: CenterDdzRoomFinishedAsk,
        spawning: Boolean,
    ): CenterDdzRoomFinishedAnswer {
        val state = getOrCreateState(actor, spawning)
        val removedRoute = state.roomId2DdzRoomRouteMap.remove(request.roomId)
        val playerIdsToRemove = removedRoute?.playerIds ?: request.playerIdsList
        for (playerId in playerIdsToRemove) {
            if (state.playerId2DdzRoomIdMap[playerId] == request.roomId) {
                state.playerId2DdzRoomIdMap.remove(playerId)
            }
        }
        logger.info { "清理终局斗地主房间路由: roomId=${request.roomId}, players=$playerIdsToRemove" }
        return CenterDdzRoomFinishedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：查询玩家是否处于未结束的斗地主房间中。
     */
    fun handleDdzRoomRouteQueryPlayer(
        actor: Actor<DdzRoomMgrActorId, DdzRoomMgrActorState>,
        request: DdzRoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): DdzRoomMgrQueryPlayerAnswer {
        val state = getOrCreateState(actor, spawning)
        val roomId = state.playerId2DdzRoomIdMap[request.playerId]
        val route = if (roomId != null) {
            state.roomId2DdzRoomRouteMap[roomId]
        } else {
            null
        }
        return if (route == null) {
            DdzRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
        } else {
            DdzRoomMgrQueryPlayerAnswer.newBuilder()
                .setInRoom(true)
                .setRoomId(route.roomId)
                .setRoomNodeId(route.roomNodeId.id)
                .setTierId(route.tierId)
                .build()
        }
    }

    /*
     功能：向 DdzRoomMgrActor 投递登记新建斗地主房间路由的 Protobuf 请求。
     */
    suspend fun callDdzRoomMgrActorRegisterRoom(request: DdzRoomMgrRegisterAsk): DdzRoomMgrRegisterAnswer {
        return actorManagerService.callProto(DdzRoomMgrActorId, request)
            ?: DdzRoomMgrRegisterAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 DdzRoomMgrActor 投递终局清理斗地主房间路由的 Protobuf 请求。
     */
    suspend fun callDdzRoomMgrActorFinishRoom(request: CenterDdzRoomFinishedAsk): CenterDdzRoomFinishedAnswer {
        return actorManagerService.callProto(DdzRoomMgrActorId, request)
            ?: CenterDdzRoomFinishedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 DdzRoomMgrActor 投递查询玩家当前活跃斗地主房间路由的 Protobuf 请求。
     */
    suspend fun callDdzRoomMgrActorQueryPlayerRoom(request: DdzRoomMgrQueryPlayerAsk): DdzRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(DdzRoomMgrActorId, request)
            ?: DdzRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }
}
