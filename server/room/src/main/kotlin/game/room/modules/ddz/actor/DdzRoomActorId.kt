package game.room.modules.ddz.actor
import game.common.actor.Actor
import game.common.actor.ActorIdBase

/**
 * 斗地主纯内存房间 Actor ID（与五子棋 RoomActorId 类型完全隔离）。
 */
data class DdzRoomActorId(val roomId: Long) : ActorIdBase
