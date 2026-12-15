package game.slg.modules.battle.actor

import game.common.actor.ActorIdBase

/*
 功能：SlgBattleActor 唯一标识（按场次 battleId 按需拉起与自动回收）。
 */
data class SlgBattleActorId(
    val battleId: Long,
) : ActorIdBase
