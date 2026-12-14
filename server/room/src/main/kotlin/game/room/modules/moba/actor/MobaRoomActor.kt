package game.room.modules.moba.actor

import game.common.actor.Actor

/*
 功能：单局 5v5 英雄峡谷纯内存房间 Actor 类型别名，驱动 20Hz 帧同步、盲选、加载与共识结算。
 */
typealias MobaRoomActor = Actor<MobaRoomActorId, MobaRoomActorState>
