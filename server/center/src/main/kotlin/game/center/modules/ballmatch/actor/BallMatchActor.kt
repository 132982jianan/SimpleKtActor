package game.center.modules.ballmatch.actor

import game.common.actor.Actor

/*
 功能：球球大作战匹配队列单例 Actor 类型别名，串行管理各场次匹配队列与短倒计时补 AI 开房。
 */
typealias BallMatchActor = Actor<BallMatchActorId, BallMatchActorState>
