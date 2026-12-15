package game.common.db.model.slg

import kotlinx.serialization.Serializable

/**
 * KvK 跨服战场单个区服阵营积分统计。
 */
@Serializable
data class SlgKvkSectorRecord(
    val sectorId: Int,
    val score: Long = 0L,
    val totalKills: Long = 0L,
)
