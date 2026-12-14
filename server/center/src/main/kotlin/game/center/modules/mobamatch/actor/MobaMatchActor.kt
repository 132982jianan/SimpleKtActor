package game.center.modules.mobamatch.actor

import game.common.actor.Actor

/*
 功能：5v5 英雄峡谷匹配单例 Actor 类型别名，串行管理公共 5v5 匹配队列与超时补 AI。
 */
typealias MobaMatchActor = Actor<MobaMatchActorId, MobaMatchActorState>
