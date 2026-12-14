package game.center.modules.mjroommgr.actor

import game.common.actor.Actor

/*
 功能：经典大众麻将房间路由管理单例 Actor 类型别名，维护玩家与麻将房间映射关系。
 */
typealias MjRoomMgrActor = Actor<MjRoomMgrActorId, MjRoomMgrActorState>
