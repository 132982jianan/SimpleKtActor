package game.slg.modules.rally.actor

import game.common.actor.ActorIdBase

/*
 功能：SlgRallyActor 唯一标识（按单次集结 rallyId 独立拉起）。
 */
data class SlgRallyActorId(
    val rallyId: Long,
) : ActorIdBase
