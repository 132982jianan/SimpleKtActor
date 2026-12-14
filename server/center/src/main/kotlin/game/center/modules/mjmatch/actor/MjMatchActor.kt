package game.center.modules.mjmatch.actor

import game.common.actor.Actor

/*
 功能：经典大众麻将匹配单例 Actor 类型别名，串行管理各场次四人匹配队列与开房调度。
 */
typealias MjMatchActor = Actor<MjMatchActorId, MjMatchActorState>
