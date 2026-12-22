package game.center.modules.ddzroommgr.manager

import game.center.modules.ddzroommgr.actor.DdzRoomMgrActor
import game.center.modules.ddzroommgr.actor.DdzRoomMgrActorId
import game.center.modules.ddzroommgr.actor.DdzRoomMgrActorState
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

    private fun ensureState(ddzRoomMgrActor: DdzRoomMgrActor): DdzRoomMgrActorState {
        if (!ddzRoomMgrActor.hasState()) {
            ddzRoomMgrActor.state = DdzRoomMgrActorState()
        }
        return ddzRoomMgrActor.state
    }

    /*
     功能：登记斗地主房间与三方玩家路由索引。
     */
    fun handleDdzRoomRouteRegister(
        ddzRoomMgrActor: DdzRoomMgrActor,
        ddzRoomMgrRegisterAsk: DdzRoomMgrRegisterAsk,
    ): DdzRoomMgrRegisterAnswer {
        // 1. 构造房间路由对象并写入房间索引表
        val ddzRoomMgrActorState = ensureState(ddzRoomMgrActor)
        val route = DdzRoomRouteInfo(
            roomId = ddzRoomMgrRegisterAsk.roomId,
            roomNodeId = NodeId(ddzRoomMgrRegisterAsk.roomNodeId),
            tierId = ddzRoomMgrRegisterAsk.tierId,
            playerIds = ddzRoomMgrRegisterAsk.playerIdsList,
        )
        ddzRoomMgrActorState.roomId2DdzRoomRouteMap[ddzRoomMgrRegisterAsk.roomId] = route
        // 2. 为全部参战玩家登记反向路由索引并记录日志
        for (playerId in ddzRoomMgrRegisterAsk.playerIdsList) {
            ddzRoomMgrActorState.playerId2DdzRoomIdMap[playerId] = ddzRoomMgrRegisterAsk.roomId
        }
        logger.info {
            "登记斗地主房间路由: roomId=${ddzRoomMgrRegisterAsk.roomId}, tierId=${ddzRoomMgrRegisterAsk.tierId}, roomNode=${ddzRoomMgrRegisterAsk.roomNodeId}, players=${ddzRoomMgrRegisterAsk.playerIdsList}"
        }
        return DdzRoomMgrRegisterAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：清理已终局斗地主房间的玩家路由索引。
     */
    fun handleDdzRoomRouteRemove(
        ddzRoomMgrActor: DdzRoomMgrActor,
        centerDdzRoomFinishedAsk: CenterDdzRoomFinishedAsk,
    ): CenterDdzRoomFinishedAnswer {
        // 1. 从房间路由表移除终局房间并确定待清理玩家集合
        val ddzRoomMgrActorState = ensureState(ddzRoomMgrActor)
        val removedRoute = ddzRoomMgrActorState.roomId2DdzRoomRouteMap.remove(centerDdzRoomFinishedAsk.roomId)
        val playerIdsToRemove = removedRoute?.playerIds ?: centerDdzRoomFinishedAsk.playerIdsList
        // 2. 按房间号匹配清理玩家反向映射，避免误删已进入新房间的路由
        for (playerId in playerIdsToRemove) {
            if (ddzRoomMgrActorState.playerId2DdzRoomIdMap[playerId] == centerDdzRoomFinishedAsk.roomId) {
                ddzRoomMgrActorState.playerId2DdzRoomIdMap.remove(playerId)
            }
        }
        logger.info { "清理终局斗地主房间路由: roomId=${centerDdzRoomFinishedAsk.roomId}, players=$playerIdsToRemove" }
        return CenterDdzRoomFinishedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：查询玩家是否处于未结束的斗地主房间中。
     */
    fun handleDdzRoomRouteQueryPlayer(
        ddzRoomMgrActor: DdzRoomMgrActor,
        ddzRoomMgrQueryPlayerAsk: DdzRoomMgrQueryPlayerAsk,
    ): DdzRoomMgrQueryPlayerAnswer {
        // 1. 通过玩家反向索引定位房间 ID 并查取对应房间路由
        val ddzRoomMgrActorState = ensureState(ddzRoomMgrActor)
        val roomId = ddzRoomMgrActorState.playerId2DdzRoomIdMap[ddzRoomMgrQueryPlayerAsk.playerId]
        val route = if (roomId != null) {
            ddzRoomMgrActorState.roomId2DdzRoomRouteMap[roomId]
        } else {
            null
        }
        // 2. 组装在房状态及节点/场次路由响应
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
    suspend fun callDdzRoomMgrActorRegisterRoom(ddzRoomMgrRegisterAsk: DdzRoomMgrRegisterAsk): DdzRoomMgrRegisterAnswer {
        return actorManagerService.callProto(DdzRoomMgrActorId, ddzRoomMgrRegisterAsk)
            ?: DdzRoomMgrRegisterAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 DdzRoomMgrActor 投递终局清理斗地主房间路由的 Protobuf 请求。
     */
    suspend fun callDdzRoomMgrActorFinishRoom(
        centerDdzRoomFinishedAsk: CenterDdzRoomFinishedAsk,
    ): CenterDdzRoomFinishedAnswer {
        return actorManagerService.callProto(DdzRoomMgrActorId, centerDdzRoomFinishedAsk)
            ?: CenterDdzRoomFinishedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 DdzRoomMgrActor 投递查询玩家当前活跃斗地主房间路由的 Protobuf 请求。
     */
    suspend fun callDdzRoomMgrActorQueryPlayerRoom(
        ddzRoomMgrQueryPlayerAsk: DdzRoomMgrQueryPlayerAsk,
    ): DdzRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(DdzRoomMgrActorId, ddzRoomMgrQueryPlayerAsk)
            ?: DdzRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }
}
