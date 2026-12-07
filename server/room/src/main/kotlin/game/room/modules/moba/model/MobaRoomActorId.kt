package game.room.modules.moba.model

import game.common.actor.ActorIdBase

/**
 * 5v5 英雄峡谷对局房间 Actor 唯一标识（与五子棋/斗地主/麻将/捕鱼隔离）。
 */
data class MobaRoomActorId(
    val roomId: Long,
) : ActorIdBase
