package game.center.modules.mjroommgr.actor
import game.center.modules.mjroommgr.model.MjRoomRouteInfo
import game.common.actor.ActorStateBase

/**
 * Center 经典麻将房间路由表运行时状态。
 */
class MjRoomMgrActorState(
    val roomId2MjRoomRouteMap: LinkedHashMap<Long, MjRoomRouteInfo> = LinkedHashMap(),
    val playerId2MjRoomIdMap: LinkedHashMap<Long, Long> = LinkedHashMap(),
) : ActorStateBase<MjRoomMgrActorId>
