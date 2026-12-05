package game.game.modules.player.model

import game.common.actor.ActorIdBase

/*
 功能：PlayerActor 唯一标识数据模型。
 */
data class PlayerActorId(
    val playerId: Long,
) : ActorIdBase
