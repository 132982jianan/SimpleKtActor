package game.center.modules.gomokumatch.actor

import game.common.actor.Actor

/*
 功能：五子棋匹配单例 Actor 类型别名，串行管理双人快速匹配队列与开房调度。
 */
typealias GomokuMatchActor = Actor<GomokuMatchActorId, GomokuMatchActorState>
