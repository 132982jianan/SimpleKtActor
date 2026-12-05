package game.room.modules.room.model

import game.common.actor.ActorIdBase

/*
 功能：RoomActor 唯一标识数据模型。
 */
data class RoomActorId(
    val roomId: Long,
) : ActorIdBase
