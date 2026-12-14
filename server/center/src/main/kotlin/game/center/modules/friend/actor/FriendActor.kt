package game.center.modules.friend.actor

import game.common.actor.Actor

/*
 功能：单玩家好友 Actor 类型别名，独占读写 DbFriend(playerId) 并串行裁决双边关系变更。
 */
typealias FriendActor = Actor<FriendActorId, FriendActorState>
