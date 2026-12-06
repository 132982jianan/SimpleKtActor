package game.room.modules.gomoku.model

import game.common.actor.ActorIdBase

/*
 功能：GomokuRoomActor 唯一标识数据模型。
 */
data class GomokuRoomActorId(
    val roomId: Long,
) : ActorIdBase
