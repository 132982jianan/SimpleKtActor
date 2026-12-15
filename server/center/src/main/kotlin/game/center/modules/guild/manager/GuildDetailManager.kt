package game.center.modules.guild.manager

import game.center.modules.guild.actor.GuildManagerActor
import game.center.modules.player.CenterPlayerService
import game.common.db.DbGuild
import game.common.db.model.GuildMember
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.GuildApplyInfo
import game.proto.GuildDetail
import game.proto.GuildMemberInfo
import game.proto.GuildRole
import game.rpc.proto.GuildBriefIndex

/*
 功能：公会 Protobuf 详情视图与简要索引快照组装管理器。
 */
object GuildDetailManager : IService {
    // 跨模块玩家资料查询入口
    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    /*
     功能：归一化公会名称（用于唯一性校验）。
     */
    fun normalizeName(name: String): String {
        return name.trim().lowercase()
    }

    /*
     功能：将持久化公会文档组装为客户端展示所需的 GuildDetail Protobuf。
     */
    suspend fun buildDetail(dbGuild: DbGuild): GuildDetail {
        val relatedPlayerIds = linkedSetOf<Long>()
        relatedPlayerIds.addAll(dbGuild.members.keys)
        relatedPlayerIds.addAll(dbGuild.applies.keys)
        val playerId2PlayerBriefMap = centerPlayerService.getOrLoadBriefs(relatedPlayerIds)

        val guildDetailBuilder = GuildDetail.newBuilder()
            .setGuildId(dbGuild._id)
            .setName(dbGuild.name)
            .setNotice(dbGuild.notice)
            .setMaxMembers(dbGuild.maxMembers)
            .setAutoJoin(dbGuild.autoJoin)
            .setCreatedAt(dbGuild.createdAt.toEpochMilliseconds())
            .setSectorId(dbGuild.sectorId)

        val sortedMembers = dbGuild.members.values.sortedWith(
            compareByDescending<GuildMember> { it.role }
                .thenBy { it.joinedAt },
        )
        for (member in sortedMembers) {
            val memberBrief = playerId2PlayerBriefMap[member.playerId] ?: continue
            val role = GuildRole.forNumber(member.role) ?: GuildRole.GuildRoleMember
            guildDetailBuilder.addMembers(
                GuildMemberInfo.newBuilder()
                    .setBrief(memberBrief)
                    .setRole(role)
                    .setJoinedAt(member.joinedAt.toEpochMilliseconds())
                    .build(),
            )
        }

        val sortedApplies = dbGuild.applies.values.sortedByDescending { it.applyAt }
        for (apply in sortedApplies) {
            val applicantBrief = playerId2PlayerBriefMap[apply.playerId] ?: continue
            guildDetailBuilder.addApplies(
                GuildApplyInfo.newBuilder()
                    .setApplicant(applicantBrief)
                    .setApplyAt(apply.applyAt.toEpochMilliseconds())
                    .build(),
            )
        }
        return guildDetailBuilder.build()
    }

    /*
     功能：构建供 GuildManagerActor 内存缓存的 GuildBriefIndex Protobuf 索引。
     */
    suspend fun buildBriefIndex(dbGuild: DbGuild): GuildBriefIndex {
        val leader = dbGuild.members.values.firstOrNull { it.role == GuildRole.GuildRoleLeader.number }
        val leaderId = leader?.playerId ?: 0L
        val leaderName = if (leaderId != 0L) {
            centerPlayerService.getOrLoadBrief(leaderId)?.nickname ?: leaderId.toString()
        } else {
            ""
        }
        return GuildBriefIndex.newBuilder()
            .setGuildId(dbGuild._id)
            .setName(dbGuild.name)
            .setNotice(dbGuild.notice)
            .setMemberCount(dbGuild.members.size)
            .setMaxMembers(dbGuild.maxMembers)
            .setAutoJoin(dbGuild.autoJoin)
            .setLeaderId(leaderId)
            .setLeaderName(leaderName)
            .setSectorId(dbGuild.sectorId)
            .build()
    }
}
