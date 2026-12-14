package game.center.modules.fishroommgr.actor
import game.common.actor.Actor
import game.common.actor.ActorIdBase

/**
 * Center 全局捕鱼房间池与路由表管理器单例 Actor 标识。
 */
data object FishRoomMgrActorId : ActorIdBase {
    override fun toString(): String = "FishRoomMgrActor"
}
