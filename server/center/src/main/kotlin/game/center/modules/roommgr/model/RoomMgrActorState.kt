package game.center.modules.roommgr.model

import game.common.actor.ActorStateBase

/*
 功能：RoomMgrActor 纯内存房间路由状态数据模型。
 */
data class RoomMgrActorState(
    val roomId2RoomRouteInfoMap: MutableMap<Long, RoomRouteInfo> = mutableMapOf(),
    val playerId2RoomIdMap: MutableMap<Long, Long> = mutableMapOf(),
) : ActorStateBase<RoomMgrActorId>
