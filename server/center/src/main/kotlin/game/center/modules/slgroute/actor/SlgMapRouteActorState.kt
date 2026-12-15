package game.center.modules.slgroute.actor

import game.common.actor.ActorStateBase

/*
 功能：SlgMapRouteActor 内存路由表状态（mapId -> slgNodeId）。
 */
data class SlgMapRouteActorState(
    val mapId2SlgNodeIdMap: MutableMap<Int, Int> = linkedMapOf(),
) : ActorStateBase<SlgMapRouteActorId>
