package game.center.modules.guild.model

import game.common.actor.ActorStateBase
import game.rpc.proto.GuildBriefIndex

/*
 功能：GuildManagerActor 内存全局索引状态数据模型。
 */
data class GuildManagerActorState(
    val guildId2GuildBriefIndexMap: MutableMap<Long, GuildBriefIndex> = mutableMapOf(),
    val guildName2GuildIdMap: MutableMap<String, Long> = mutableMapOf(),
    val playerId2GuildIdMap: MutableMap<Long, Long> = mutableMapOf(),
    val playerId2PendingApplyGuildIdSetMap: MutableMap<Long, MutableSet<Long>> = mutableMapOf(),
) : ActorStateBase<GuildManagerActorId>
