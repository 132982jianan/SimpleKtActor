package game.center.modules.fishroommgr.actor
import game.center.modules.fishroommgr.model.FishRoomSummary
import game.common.actor.ActorStateBase

/**
 * FishRoomMgrActor 纯内存状态：按场次维护动态捕鱼房间池与玩家路由映射。
 */
class FishRoomMgrActorState : ActorStateBase<FishRoomMgrActorId> {
    // roomId -> 捕鱼房间摘要
    val roomId2FishRoomSummaryMap: LinkedHashMap<Long, FishRoomSummary> = LinkedHashMap()

    // tierId -> 该场次活跃房间 ID 集合
    val tierId2RoomIdSetMap: LinkedHashMap<Int, LinkedHashSet<Long>> = LinkedHashMap()

    // playerId -> 当前所在捕鱼房间 ID
    val playerId2FishRoomIdMap: LinkedHashMap<Long, Long> = LinkedHashMap()
}
