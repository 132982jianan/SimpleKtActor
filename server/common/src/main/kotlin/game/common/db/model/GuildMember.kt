package game.common.db.model

import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/**
 * 公会成员持久化记录。
 */
@Serializable
data class GuildMember(
    val playerId: Long,
    val role: Int,
    @Contextual val joinedAt: Instant,
)
