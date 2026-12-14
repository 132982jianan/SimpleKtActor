package game.room.modules.ball.actor

import game.common.actor.ActorIdBase

/*
 功能：球球大作战房间 Actor 唯一标识。
 */
data class BallRoomActorId(
    val roomId: Long,
) : ActorIdBase
