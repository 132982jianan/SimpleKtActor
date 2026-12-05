package game.room.modules.fish.model

import game.common.actor.ActorIdBase

/**
 * 多人在线捕鱼场景 Actor 唯一标识（与五子棋、斗地主、麻将 ActorId 严格隔离）。
 */
data class FishSceneActorId(val roomId: Long) : ActorIdBase {
    override fun toString(): String = "FishSceneActor($roomId)"
}
