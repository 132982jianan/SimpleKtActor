package game.slg.modules.world.actor

import game.common.actor.Actor

/*
 功能：SLG 轻量全局世界协调 Actor 类型别名（管理落点、玩家主城/部队全局路由索引、王座关隘归属与宏观沙盘）。
 */
typealias SlgWorldCoordActor = Actor<SlgWorldCoordActorId, SlgWorldCoordActorState>
