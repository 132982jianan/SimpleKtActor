package game.common.db

import game.common.time.GameClock
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import game.common.db.model.GuildApply
import game.common.db.model.GuildMember
import game.common.db.model.slg.SlgGuildHelpData
import game.common.modules.guild.config.GuildConfigModule
import game.common.mongo.DbDocument
import kotlinx.serialization.Serializable

/**
 * 公会主体持久化文档（集合名：Guild），按 sectorId 分服隔离并承载 SLG 联盟帮助、科技与领地扩展。
 */
@Serializable
data class DbGuild(
    override val _id: Long,
    val name: String,
    val sectorId: Int = 1,
    val notice: String = "",
    val maxMembers: Int = GuildConfigModule.maxMembers,
    val autoJoin: Boolean = false,
    @Contextual val createdAt: Instant = GameClock.now(),
    val members: Map<Long, GuildMember> = emptyMap(),
    val applies: Map<Long, GuildApply> = emptyMap(),
    val slgTechLevels: Map<Int, Int> = emptyMap(),
    val slgTechExp: Map<Int, Long> = emptyMap(),
    val slgHelps: List<SlgGuildHelpData> = emptyList(),
    val slgTotalPower: Long = 0L,
) : DbDocument<Long>
