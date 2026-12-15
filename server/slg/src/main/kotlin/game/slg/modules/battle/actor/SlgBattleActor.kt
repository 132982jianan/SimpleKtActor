package game.slg.modules.battle.actor

import game.common.actor.Actor

/*
 功能：独立热点实时战斗 Actor 类型别名（双频 2Hz 空间追击拉扯 + 1Hz Skill/Effect/Buff 战斗结算）。
 */
typealias SlgBattleActor = Actor<SlgBattleActorId, SlgBattleActorState>
