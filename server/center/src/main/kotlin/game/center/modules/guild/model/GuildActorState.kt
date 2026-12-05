package game.center.modules.guild.model

import game.common.actor.ActorStateBase
import game.common.db.DbGuild
import game.proto.ChatMessage

/*
 功能：单个公会 GuildActor 运行时状态数据模型。
 */
data class GuildActorState(
    var dbGuild: DbGuild,
    val chatHistory: ArrayDeque<ChatMessage> = ArrayDeque(),
) : ActorStateBase<GuildActorId>
