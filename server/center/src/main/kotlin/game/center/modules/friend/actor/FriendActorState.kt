package game.center.modules.friend.actor
import game.common.actor.ActorStateBase
import game.common.db.DbFriend

/*
 功能：单玩家 FriendActor 运行时状态数据模型。
 */
data class FriendActorState(
    var dbFriend: DbFriend,
) : ActorStateBase<FriendActorId>
