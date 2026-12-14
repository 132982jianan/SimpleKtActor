package game.room.modules.fish.actor

import game.common.actor.Actor

/*
 功能：单个多人捕鱼场景房间 Actor 类型别名，驱动 20Hz 物理碰撞、座位弹药托管与特技鱼。
 */
typealias FishSceneActor = Actor<FishSceneActorId, FishSceneActorState>
