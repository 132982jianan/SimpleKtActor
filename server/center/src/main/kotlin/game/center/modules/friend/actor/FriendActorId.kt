package game.center.modules.friend.actor
import game.common.actor.ActorIdBase

/*
 功能：单玩家 FriendActor 唯一标识数据模型。
 */
data class FriendActorId(
    val playerId: Long,
) : ActorIdBase
