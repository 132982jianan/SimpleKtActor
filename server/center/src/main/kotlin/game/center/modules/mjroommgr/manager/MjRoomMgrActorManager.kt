package game.center.modules.mjroommgr.manager

import game.center.modules.mjroommgr.actor.MjRoomMgrActor
import game.center.modules.mjroommgr.actor.MjRoomMgrActorId
import game.center.modules.mjroommgr.actor.MjRoomMgrActorState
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

    private fun ensureState(mjRoomMgrActor: MjRoomMgrActor): MjRoomMgrActorState {
        if (!mjRoomMgrActor.hasState()) {
            mjRoomMgrActor.state = MjRoomMgrActorState()
        }
        return mjRoomMgrActor.state
    }

    /*
     功能：登记麻将房间与四方玩家路由索引。
     */
    fun handleMjRoomRouteRegister(
        mjRoomMgrActor: MjRoomMgrActor,
        mjRoomMgrRegisterAsk: MjRoomMgrRegisterAsk,
    ): MjRoomMgrRegisterAnswer {
        // 1. 构建麻将房间路由对象并写入房间索引表
        val mjRoomMgrActorState = ensureState(mjRoomMgrActor)
        val route = MjRoomRouteInfo(
            roomId = mjRoomMgrRegisterAsk.roomId,
            roomNodeId = NodeId(mjRoomMgrRegisterAsk.roomNodeId),
            tierId = mjRoomMgrRegisterAsk.tierId,
            playerIds = mjRoomMgrRegisterAsk.playerIdsList,
        )
        mjRoomMgrActorState.roomId2MjRoomRouteMap[mjRoomMgrRegisterAsk.roomId] = route
        // 2. 为四位参战玩家登记反向路由映射并记录日志
        for (playerId in mjRoomMgrRegisterAsk.playerIdsList) {
            mjRoomMgrActorState.playerId2MjRoomIdMap[playerId] = mjRoomMgrRegisterAsk.roomId
        }
        logger.info {
            "登记麻将房间路由: roomId=${mjRoomMgrRegisterAsk.roomId}, tierId=${mjRoomMgrRegisterAsk.tierId}, roomNode=${mjRoomMgrRegisterAsk.roomNodeId}, players=${mjRoomMgrRegisterAsk.playerIdsList}"
        }
        return MjRoomMgrRegisterAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：清理已终局麻将房间的玩家路由索引。
     */
    fun handleMjRoomRouteRemove(
        mjRoomMgrActor: MjRoomMgrActor,
        centerMjRoomFinishedAsk: CenterMjRoomFinishedAsk,
    ): CenterMjRoomFinishedAnswer {
        // 1. 移除已终局麻将房间路由并提取关联玩家列表
        val mjRoomMgrActorState = ensureState(mjRoomMgrActor)
        val removedRoute = mjRoomMgrActorState.roomId2MjRoomRouteMap.remove(centerMjRoomFinishedAsk.roomId)
        val playerIdsToRemove = removedRoute?.playerIds ?: centerMjRoomFinishedAsk.playerIdsList
        // 2. 按房间号匹配清理玩家反向映射，避免误删新房路由
        for (playerId in playerIdsToRemove) {
            if (mjRoomMgrActorState.playerId2MjRoomIdMap[playerId] == centerMjRoomFinishedAsk.roomId) {
                mjRoomMgrActorState.playerId2MjRoomIdMap.remove(playerId)
            }
        }
        logger.info { "清理终局麻将房间路由: roomId=${centerMjRoomFinishedAsk.roomId}, players=$playerIdsToRemove" }
        return CenterMjRoomFinishedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：查询玩家是否处于未结束的麻将房间中。
     */
    fun handleMjRoomRouteQueryPlayer(
        mjRoomMgrActor: MjRoomMgrActor,
        mjRoomMgrQueryPlayerAsk: MjRoomMgrQueryPlayerAsk,
    ): MjRoomMgrQueryPlayerAnswer {
        // 1. 按玩家 ID 查找绑定的活跃房间 ID 及路由信息
        val mjRoomMgrActorState = ensureState(mjRoomMgrActor)
        val roomId = mjRoomMgrActorState.playerId2MjRoomIdMap[mjRoomMgrQueryPlayerAsk.playerId]
        val route = if (roomId != null) {
            mjRoomMgrActorState.roomId2MjRoomRouteMap[roomId]
        } else {
            null
        }
        // 2. 组装在房状态及节点/场次路由响应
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
    suspend fun callMjRoomMgrActorRegisterRoom(mjRoomMgrRegisterAsk: MjRoomMgrRegisterAsk): MjRoomMgrRegisterAnswer {
        return actorManagerService.callProto(MjRoomMgrActorId, mjRoomMgrRegisterAsk)
            ?: MjRoomMgrRegisterAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 MjRoomMgrActor 投递终局清理麻将房间路由的 Protobuf 请求。
     */
    suspend fun callMjRoomMgrActorFinishRoom(
        centerMjRoomFinishedAsk: CenterMjRoomFinishedAsk,
    ): CenterMjRoomFinishedAnswer {
        return actorManagerService.callProto(MjRoomMgrActorId, centerMjRoomFinishedAsk)
            ?: CenterMjRoomFinishedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 MjRoomMgrActor 投递查询玩家当前活跃麻将房间路由的 Protobuf 请求。
     */
    suspend fun callMjRoomMgrActorQueryPlayerRoom(
        mjRoomMgrQueryPlayerAsk: MjRoomMgrQueryPlayerAsk,
    ): MjRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(MjRoomMgrActorId, mjRoomMgrQueryPlayerAsk)
            ?: MjRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }
}
