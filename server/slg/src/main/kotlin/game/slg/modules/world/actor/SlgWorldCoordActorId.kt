package game.slg.modules.world.actor

import game.common.actor.ActorIdBase

/*
 功能：SlgWorldCoordActor 唯一标识（按 mapId 隔离，如 1/2/3 本服或 10001 跨服 KvK）。
 */
data class SlgWorldCoordActorId(
    val mapId: Int,
) : ActorIdBase
