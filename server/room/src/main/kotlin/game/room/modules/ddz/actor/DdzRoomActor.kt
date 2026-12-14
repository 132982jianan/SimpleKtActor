package game.room.modules.ddz.actor

import game.common.actor.Actor

/*
 功能：单局斗地主纯内存房间 Actor 类型别名，串行执行叫分、出牌、托管与终局结算。
 */
typealias DdzRoomActor = Actor<DdzRoomActorId, DdzRoomActorState>
