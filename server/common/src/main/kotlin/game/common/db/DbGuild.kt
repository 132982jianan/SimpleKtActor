package game.common.db

import game.common.time.GameClock
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import game.common.db.model.GuildApply
import game.common.db.model.GuildMember
import game.common.modules.guild.config.GuildConfigModule
import game.common.mongo.DbDocument
import kotlinx.serialization.Serializable

/**
 * 公会主体持久化文档（集合名：Guild）。
 */
@Serializable
data class DbGuild(
    override val _id: Long,
    val name: String,
    val notice: String = "",
    val maxMembers: Int = GuildConfigModule.maxMembers,
    val autoJoin: Boolean = false,
    @Contextual val createdAt: Instant = GameClock.now(),
    val members: Map<Long, GuildMember> = emptyMap(),
    val applies: Map<Long, GuildApply> = emptyMap(),
) : DbDocument<Long>
