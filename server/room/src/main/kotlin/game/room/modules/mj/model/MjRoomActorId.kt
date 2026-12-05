package game.room.modules.mj.model

import game.common.actor.ActorIdBase

/**
 * 经典大众麻将纯内存房间 Actor 唯一标识（与五子棋 RoomActorId、斗地主 DdzRoomActorId 严格隔离）。
 */
data class MjRoomActorId(
    val roomId: Long,
) : ActorIdBase {
    override fun toString(): String = "MjRoomActor($roomId)"
}
