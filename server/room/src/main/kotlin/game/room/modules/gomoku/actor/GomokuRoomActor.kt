package game.room.modules.gomoku.actor

import game.common.actor.Actor

/*
 功能：单局五子棋纯内存房间 Actor 类型别名，串行执行落子、求和、认输与棋谱归档。
 */
typealias GomokuRoomActor = Actor<GomokuRoomActorId, GomokuRoomActorState>
