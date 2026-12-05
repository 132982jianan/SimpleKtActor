package game.center.modules.mjroommgr.manager

import game.center.modules.mjroommgr.model.MjRoomMgrActorId
import game.center.modules.mjroommgr.model.MjRoomMgrActorState
import game.center.modules.mjroommgr.model.MjRoomRouteInfo
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.nacos.NodeId
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterMjRoomFinishedAnswer
import game.rpc.proto.CenterMjRoomFinishedAsk
import game.rpc.proto.MjRoomMgrQueryPlayerAnswer
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import game.rpc.proto.MjRoomMgrRegisterAnswer
import game.rpc.proto.MjRoomMgrRegisterAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：MjRoomMgrActor 生命周期与纯内存经典麻将房间路由索引管理器。
 */
object MjRoomMgrActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val logger = KotlinLogging.logger {}

    private fun getOrCreateState(
        actor: Actor<MjRoomMgrActorId, MjRoomMgrActorState>,
        spawning: Boolean,
    ): MjRoomMgrActorState {
        if (spawning || !actor.hasState()) {
            actor.state = MjRoomMgrActorState()
        }
        return actor.state
    }

    /*
     功能：登记麻将房间与四方玩家路由索引。
     */
    fun handleMjRoomRouteRegister(
        actor: Actor<MjRoomMgrActorId, MjRoomMgrActorState>,
        request: MjRoomMgrRegisterAsk,
        spawning: Boolean,
    ): MjRoomMgrRegisterAnswer {
        val state = getOrCreateState(actor, spawning)
        val route = MjRoomRouteInfo(
            roomId = request.roomId,
            roomNodeId = NodeId(request.roomNodeId),
            tierId = request.tierId,
            playerIds = request.playerIdsList,
        )
        state.roomId2MjRoomRouteMap[request.roomId] = route
        for (playerId in request.playerIdsList) {
            state.playerId2MjRoomIdMap[playerId] = request.roomId
        }
        logger.info {
            "登记麻将房间路由: roomId=${request.roomId}, tierId=${request.tierId}, roomNode=${request.roomNodeId}, players=${request.playerIdsList}"
        }
        return MjRoomMgrRegisterAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：清理已终局麻将房间的玩家路由索引。
     */
    fun handleMjRoomRouteRemove(
        actor: Actor<MjRoomMgrActorId, MjRoomMgrActorState>,
        request: CenterMjRoomFinishedAsk,
        spawning: Boolean,
    ): CenterMjRoomFinishedAnswer {
        val state = getOrCreateState(actor, spawning)
        val removedRoute = state.roomId2MjRoomRouteMap.remove(request.roomId)
        val playerIdsToRemove = removedRoute?.playerIds ?: request.playerIdsList
        for (playerId in playerIdsToRemove) {
            if (state.playerId2MjRoomIdMap[playerId] == request.roomId) {
                state.playerId2MjRoomIdMap.remove(playerId)
            }
        }
        logger.info { "清理终局麻将房间路由: roomId=${request.roomId}, players=$playerIdsToRemove" }
        return CenterMjRoomFinishedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：查询玩家是否处于未结束的麻将房间中。
     */
    fun handleMjRoomRouteQueryPlayer(
        actor: Actor<MjRoomMgrActorId, MjRoomMgrActorState>,
        request: MjRoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): MjRoomMgrQueryPlayerAnswer {
        val state = getOrCreateState(actor, spawning)
        val roomId = state.playerId2MjRoomIdMap[request.playerId]
        val route = if (roomId != null) {
            state.roomId2MjRoomRouteMap[roomId]
        } else {
            null
        }
        return if (route == null) {
            MjRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
        } else {
            MjRoomMgrQueryPlayerAnswer.newBuilder()
                .setInRoom(true)
                .setRoomId(route.roomId)
                .setRoomNodeId(route.roomNodeId.id)
                .setTierId(route.tierId)
                .build()
        }
    }

    /*
     功能：向 MjRoomMgrActor 投递登记新建麻将房间路由的 Protobuf 请求。
     */
    suspend fun callMjRoomMgrActorRegisterRoom(request: MjRoomMgrRegisterAsk): MjRoomMgrRegisterAnswer {
        return actorManagerService.callProto(MjRoomMgrActorId, request)
            ?: MjRoomMgrRegisterAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 MjRoomMgrActor 投递终局清理麻将房间路由的 Protobuf 请求。
     */
    suspend fun callMjRoomMgrActorFinishRoom(request: CenterMjRoomFinishedAsk): CenterMjRoomFinishedAnswer {
        return actorManagerService.callProto(MjRoomMgrActorId, request)
            ?: CenterMjRoomFinishedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 MjRoomMgrActor 投递查询玩家当前活跃麻将房间路由的 Protobuf 请求。
     */
    suspend fun callMjRoomMgrActorQueryPlayerRoom(request: MjRoomMgrQueryPlayerAsk): MjRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(MjRoomMgrActorId, request)
            ?: MjRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }
}
