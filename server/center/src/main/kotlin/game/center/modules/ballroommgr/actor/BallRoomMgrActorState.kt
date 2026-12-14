package game.center.modules.ballroommgr.actor

import game.center.modules.ballroommgr.model.BallRoomRouteInfo
import game.common.actor.ActorStateBase

/*
 功能：球球大作战房间路由管理单例 Actor 运行时状态。
 */
class BallRoomMgrActorState(
    val roomId2RouteInfoMap: LinkedHashMap<Long, BallRoomRouteInfo> = linkedMapOf(),
    val playerId2RoomIdMap: LinkedHashMap<Long, Long> = linkedMapOf(),
) : ActorStateBase<BallRoomMgrActorId>
