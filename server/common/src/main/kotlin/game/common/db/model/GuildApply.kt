package game.common.db.model

import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/**
 * 公会入会申请持久化记录。
 */
@Serializable
data class GuildApply(
    val playerId: Long,
    @Contextual val applyAt: Instant,
)
