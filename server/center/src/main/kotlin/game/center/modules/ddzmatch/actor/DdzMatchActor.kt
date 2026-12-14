package game.center.modules.ddzmatch.actor

import game.common.actor.Actor

/*
 功能：斗地主匹配单例 Actor 类型别名，串行管理各场次三人匹配队列与开房调度。
 */
typealias DdzMatchActor = Actor<DdzMatchActorId, DdzMatchActorState>
