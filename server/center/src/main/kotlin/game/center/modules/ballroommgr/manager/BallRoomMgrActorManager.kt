package game.center.modules.ballroommgr.manager

import game.center.modules.ballroommgr.actor.BallRoomMgrActor
import game.center.modules.ballroommgr.actor.BallRoomMgrActorState
import game.center.modules.ballroommgr.model.BallRoomRouteInfo
import game.common.nacos.NodeId
import game.common.service.IService
import game.rpc.proto.BallRoomMgrQueryPlayerAnswer
import game.rpc.proto.BallRoomMgrQueryPlayerAsk
import game.rpc.proto.BallRoomMgrRegisterAnswer
import game.rpc.proto.BallRoomMgrRegisterAsk
import game.rpc.proto.BallRoomMgrTierPlayingStatsAnswer
import game.rpc.proto.CenterBallPlayerLeftRoomAnswer
import game.rpc.proto.CenterBallPlayerLeftRoomAsk
import game.rpc.proto.CenterBallRoomFinishedAnswer
import game.rpc.proto.CenterBallRoomFinishedAsk

/*
 功能：球球大作战纯内存房间路由索引管理器。
 */
object BallRoomMgrActorManager : IService {
    /*
     功能：确保 BallRoomMgrActor 状态已初始化。
     */
    private fun ensureState(actor: BallRoomMgrActor): BallRoomMgrActorState {
        if (!actor.hasState()) {
            actor.state = BallRoomMgrActorState()
        }
        return actor.state
    }

    /*
     功能：登记新建球球房间及参战真人玩家路由映射。
     */
    fun handleRegisterRoom(actor: BallRoomMgrActor, ask: BallRoomMgrRegisterAsk): BallRoomMgrRegisterAnswer {
        // 1. 构建球球房间路由信息并登记到房间索引表
        val state = ensureState(actor)
        val playerSet = LinkedHashSet<Long>(ask.playerIdsList)
        val routeInfo = BallRoomRouteInfo(
            roomId = ask.roomId,
            roomNodeId = NodeId(ask.roomNodeId),
            tierId = ask.tierId,
            playerIdSet = playerSet,
        )
        state.roomId2RouteInfoMap[ask.roomId] = routeInfo
        // 2. 为所有参战真人建立玩家到房间的反向映射
        for (playerId in playerSet) {
            state.playerId2RoomIdMap[playerId] = ask.roomId
        }
        return BallRoomMgrRegisterAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：查询指定玩家当前是否处于活跃球球房间中。
     */
    fun handleQueryPlayer(actor: BallRoomMgrActor, ask: BallRoomMgrQueryPlayerAsk): BallRoomMgrQueryPlayerAnswer {
        // 1. 按玩家 ID 查找绑定的活跃房间 ID
        val state = ensureState(actor)
        val roomId = state.playerId2RoomIdMap[ask.playerId]
            ?: return BallRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
        // 2. 校验房间路由是否仍有效，失效则清理残留映射并返回未在房
        val routeInfo = state.roomId2RouteInfoMap[roomId]
            ?: run {
                state.playerId2RoomIdMap.remove(ask.playerId)
                return BallRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
            }
        return BallRoomMgrQueryPlayerAnswer.newBuilder()
            .setInRoom(true)
            .setRoomId(routeInfo.roomId)
            .setRoomNodeId(routeInfo.roomNodeId.id)
            .setTierId(routeInfo.tierId)
            .build()
    }

    /*
     功能：玩家主动退房时注销其个人球球房间路由。
     */
    fun handlePlayerLeftRoom(actor: BallRoomMgrActor, ask: CenterBallPlayerLeftRoomAsk): CenterBallPlayerLeftRoomAnswer {
        val state = ensureState(actor)
        val currentRoomId = state.playerId2RoomIdMap[ask.playerId]
        if (currentRoomId == ask.roomId) {
            state.playerId2RoomIdMap.remove(ask.playerId)
        }
        state.roomId2RouteInfoMap[ask.roomId]?.playerIdSet?.remove(ask.playerId)
        return CenterBallPlayerLeftRoomAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：球球房间结束或销毁时注销整个房间及全部残留玩家路由。
     */
    fun handleRoomFinished(actor: BallRoomMgrActor, ask: CenterBallRoomFinishedAsk): CenterBallRoomFinishedAnswer {
        // 1. 移除房间路由记录并清理缓存中绑定的玩家映射
        val state = ensureState(actor)
        val removedRoute = state.roomId2RouteInfoMap.remove(ask.roomId)
        if (removedRoute != null) {
            for (playerId in removedRoute.playerIdSet) {
                if (state.playerId2RoomIdMap[playerId] == ask.roomId) {
                    state.playerId2RoomIdMap.remove(playerId)
                }
            }
        }
        // 2. 兜底清理请求参数中携带的残留玩家映射
        for (playerId in ask.playerIdsList) {
            if (state.playerId2RoomIdMap[playerId] == ask.roomId) {
                state.playerId2RoomIdMap.remove(playerId)
            }
        }
        return CenterBallRoomFinishedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：统计各球球场次当前在线在玩真人人数。
     */
    fun handleTierPlayingStats(actor: BallRoomMgrActor): BallRoomMgrTierPlayingStatsAnswer {
        val state = ensureState(actor)
        val tierId2CountMap = LinkedHashMap<Int, Int>()
        for (routeInfo in state.roomId2RouteInfoMap.values) {
            tierId2CountMap[routeInfo.tierId] = (tierId2CountMap[routeInfo.tierId] ?: 0) + routeInfo.playerIdSet.size
        }
        return BallRoomMgrTierPlayingStatsAnswer.newBuilder()
            .putAllTierId2PlayingCountMap(tierId2CountMap)
            .build()
    }
}
