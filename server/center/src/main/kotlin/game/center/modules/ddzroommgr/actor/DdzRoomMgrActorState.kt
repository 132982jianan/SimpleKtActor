package game.center.modules.ddzroommgr.actor
import game.center.modules.ddzroommgr.model.DdzRoomRouteInfo
import game.common.actor.ActorStateBase

/**
 * DdzRoomMgrActor 纯内存房间与玩家路由索引状态。
 */
class DdzRoomMgrActorState(
    val roomId2DdzRoomRouteMap: MutableMap<Long, DdzRoomRouteInfo> = LinkedHashMap(),
    val playerId2DdzRoomIdMap: MutableMap<Long, Long> = LinkedHashMap(),
) : ActorStateBase<DdzRoomMgrActorId>
