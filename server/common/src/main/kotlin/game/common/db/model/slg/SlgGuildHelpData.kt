package game.common.db.model.slg

import kotlinx.serialization.Serializable

/**
 * SLG 联盟待帮助队列记录（持久化于 DbGuild）。
 */
@Serializable
data class SlgGuildHelpData(
    val helpId: String,
    val playerId: Long,
    val nickname: String,
    val queueId: String,
    val queueType: Int,
    val helpCount: Int = 0,
    val maxHelpCount: Int = 5,
    val helperPlayerIds: List<Long> = emptyList(),
)
