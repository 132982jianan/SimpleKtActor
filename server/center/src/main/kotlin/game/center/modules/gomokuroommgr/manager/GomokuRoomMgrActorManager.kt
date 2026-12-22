package game.center.modules.gomokuroommgr.manager

import game.center.modules.gomokuroommgr.actor.GomokuRoomMgrActor
import game.center.modules.gomokuroommgr.actor.GomokuRoomMgrActorId
import game.center.modules.gomokuroommgr.actor.GomokuRoomMgrActorState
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

    private fun ensureState(gomokuRoomMgrActor: GomokuRoomMgrActor): GomokuRoomMgrActorState {
        if (!gomokuRoomMgrActor.hasState()) {
            gomokuRoomMgrActor.state = GomokuRoomMgrActorState()
        }
        return gomokuRoomMgrActor.state
    }

    /*
     功能：登记五子棋房间与参赛玩家的路由，用于断线重连。
     */
    fun handleGomokuRoomRouteRegister(
        gomokuRoomMgrActor: GomokuRoomMgrActor,
        gomokuRoomMgrRegisterAsk: GomokuRoomMgrRegisterAsk,
    ): GomokuRoomMgrRegisterAnswer {
        val gomokuRoomMgrActorState = ensureState(gomokuRoomMgrActor)
        val roomRoute = GomokuRoomRouteInfo(
            gomokuRoomMgrRegisterAsk.roomId,
            NodeId(gomokuRoomMgrRegisterAsk.roomNodeId),
            gomokuRoomMgrRegisterAsk.playerIdsList,
        )
        gomokuRoomMgrActorState.roomId2RoomRouteInfoMap[gomokuRoomMgrRegisterAsk.roomId] = roomRoute
        for (playerId in gomokuRoomMgrRegisterAsk.playerIdsList) {
            gomokuRoomMgrActorState.playerId2RoomIdMap[playerId] = gomokuRoomMgrRegisterAsk.roomId
        }
        logger.info {
            "登记五子棋房间路由: roomId=${gomokuRoomMgrRegisterAsk.roomId}, roomNode=${gomokuRoomMgrRegisterAsk.roomNodeId}, players=${gomokuRoomMgrRegisterAsk.playerIdsList}"
        }
        return GomokuRoomMgrRegisterAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：清除已结束五子棋房间的玩家路由。
     */
    fun handleGomokuRoomRouteRemove(
        gomokuRoomMgrActor: GomokuRoomMgrActor,
        centerGomokuRoomFinishedAsk: CenterGomokuRoomFinishedAsk,
    ): CenterGomokuRoomFinishedAnswer {
        // 1. 移除终局五子棋房间路由并获取关联玩家列表
        val gomokuRoomMgrActorState = ensureState(gomokuRoomMgrActor)
        val removedRoomRoute = gomokuRoomMgrActorState.roomId2RoomRouteInfoMap.remove(centerGomokuRoomFinishedAsk.roomId)
        val playerIdsToRemove = removedRoomRoute?.playerIds ?: centerGomokuRoomFinishedAsk.playerIdsList
        // 2. 清理仍指向该房间的玩家反向路由映射
        for (playerId in playerIdsToRemove) {
            if (gomokuRoomMgrActorState.playerId2RoomIdMap[playerId] == centerGomokuRoomFinishedAsk.roomId) {
                gomokuRoomMgrActorState.playerId2RoomIdMap.remove(playerId)
            }
        }
        logger.info { "清理终局五子棋房间路由: roomId=${centerGomokuRoomFinishedAsk.roomId}, players=$playerIdsToRemove" }
        return CenterGomokuRoomFinishedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：按玩家 ID 查询未结束五子棋对局的房间及 Room 节点。
     */
    fun handleGomokuRoomRouteQueryPlayer(
        gomokuRoomMgrActor: GomokuRoomMgrActor,
        gomokuRoomMgrQueryPlayerAsk: GomokuRoomMgrQueryPlayerAsk,
    ): GomokuRoomMgrQueryPlayerAnswer {
        // 1. 通过玩家反向索引查找活跃房间 ID 及路由信息
        val gomokuRoomMgrActorState = ensureState(gomokuRoomMgrActor)
        val roomId = gomokuRoomMgrActorState.playerId2RoomIdMap[gomokuRoomMgrQueryPlayerAsk.playerId]
        val roomRoute = if (roomId != null) {
            gomokuRoomMgrActorState.roomId2RoomRouteInfoMap[roomId]
        } else {
            null
        }
        // 2. 返回玩家是否在房以及对应房间与 Room 节点路由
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
    suspend fun callGomokuRoomMgrActorRegisterRoom(
        gomokuRoomMgrRegisterAsk: GomokuRoomMgrRegisterAsk,
    ): GomokuRoomMgrRegisterAnswer {
        return actorManagerService.callProto(GomokuRoomMgrActorId, gomokuRoomMgrRegisterAsk)
            ?: GomokuRoomMgrRegisterAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：使用 Protobuf 清理终局五子棋房间路由。
     */
    suspend fun callGomokuRoomMgrActorFinishRoom(
        centerGomokuRoomFinishedAsk: CenterGomokuRoomFinishedAsk,
    ): CenterGomokuRoomFinishedAnswer {
        return actorManagerService.callProto(GomokuRoomMgrActorId, centerGomokuRoomFinishedAsk)
            ?: CenterGomokuRoomFinishedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：使用 Protobuf 查询玩家当前活跃五子棋房间路由。
     */
    suspend fun callGomokuRoomMgrActorQueryPlayerRoom(
        gomokuRoomMgrQueryPlayerAsk: GomokuRoomMgrQueryPlayerAsk,
    ): GomokuRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(GomokuRoomMgrActorId, gomokuRoomMgrQueryPlayerAsk)
            ?: GomokuRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }
}
