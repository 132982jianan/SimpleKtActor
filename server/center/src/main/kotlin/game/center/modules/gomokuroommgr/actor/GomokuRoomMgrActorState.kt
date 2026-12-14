package game.center.modules.gomokuroommgr.actor
import game.center.modules.gomokuroommgr.model.GomokuRoomRouteInfo
import game.common.actor.ActorStateBase

/*
 功能：GomokuRoomMgrActor 纯内存五子棋房间路由状态数据模型。
 */
data class GomokuRoomMgrActorState(
    val roomId2RoomRouteInfoMap: MutableMap<Long, GomokuRoomRouteInfo> = mutableMapOf(),
    val playerId2RoomIdMap: MutableMap<Long, Long> = mutableMapOf(),
) : ActorStateBase<GomokuRoomMgrActorId>
