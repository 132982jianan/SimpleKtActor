package game.slg.modules.region.actor

import game.common.actor.Actor

/*
 功能：SLG 空间分块 Actor 类型别名（600×600 地图切分为 6×6=36 块，每块 100×100 并行串行负责占格/行军/采集/AOI/脏盘）。
 */
typealias SlgRegionActor = Actor<SlgRegionActorId, SlgRegionActorState>
