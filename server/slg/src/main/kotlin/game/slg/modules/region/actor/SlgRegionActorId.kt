package game.slg.modules.region.actor

import game.common.actor.ActorIdBase

/*
 功能：SlgRegionActor 唯一标识（mapId + regionX + regionY）。
 */
data class SlgRegionActorId(
    val mapId: Int,
    val regionX: Int,
    val regionY: Int,
) : ActorIdBase
