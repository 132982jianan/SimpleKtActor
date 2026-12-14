package game.center.modules.ballroommgr.actor

import game.common.actor.Actor

/*
 功能：球球大作战房间路由管理单例 Actor 类型别名，维护玩家与活跃球球房间映射并参与六玩法互斥。
 */
typealias BallRoomMgrActor = Actor<BallRoomMgrActorId, BallRoomMgrActorState>
