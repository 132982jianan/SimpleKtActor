package game.center.modules.guild.model

import game.common.actor.ActorIdBase

/*
 功能：单个公会 GuildActor 唯一标识数据模型。
 */
data class GuildActorId(
    val guildId: Long,
) : ActorIdBase
