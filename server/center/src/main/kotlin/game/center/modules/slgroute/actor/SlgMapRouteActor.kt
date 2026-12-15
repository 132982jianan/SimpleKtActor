package game.center.modules.slgroute.actor

import game.common.actor.Actor

/*
 功能：SLG 地图路由表 Actor 类型别名（维护权威 mapId -> slgNodeId 映射）。
 */
typealias SlgMapRouteActor = Actor<SlgMapRouteActorId, SlgMapRouteActorState>
