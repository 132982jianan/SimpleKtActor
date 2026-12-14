package game.room.modules.mj.actor

import game.common.actor.Actor

/*
 功能：单局经典大众麻将纯内存房间 Actor 类型别名，串行执行摸打、吃碰杠胡与算番结算。
 */
typealias MjRoomActor = Actor<MjRoomActorId, MjRoomActorState>
