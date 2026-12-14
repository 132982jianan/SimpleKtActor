package game.center.modules.friend.actor

import game.common.actor.Actor

/*
 功能：好友管理器单例 Actor 类型别名，负责活跃玩家搜索、推荐与跨好友路由。
 */
typealias FriendManagerActor = Actor<FriendManagerActorId, FriendManagerActorState>
