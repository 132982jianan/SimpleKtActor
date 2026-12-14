package game.room.modules.ball.actor

import game.common.actor.Actor

/*
 功能：单局球球大作战纯内存房间 Actor 类型别名，驱动 20Hz 权威物理碰撞、动态网格 AOI、房内 AI 与 10Hz 差量同步。
 */
typealias BallRoomActor = Actor<BallRoomActorId, BallRoomActorState>
