package game.center.modules.ddzroommgr.actor

import game.common.actor.Actor

/*
 功能：斗地主房间路由管理单例 Actor 类型别名，维护玩家与斗地主房间映射关系。
 */
typealias DdzRoomMgrActor = Actor<DdzRoomMgrActorId, DdzRoomMgrActorState>
