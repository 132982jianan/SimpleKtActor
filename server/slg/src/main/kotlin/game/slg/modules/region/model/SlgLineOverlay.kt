package game.slg.modules.region.model

import game.common.db.model.slg.SlgTilePoint
import kotlinx.serialization.Serializable

/**
 * 跨 Region 同步的穿格行军光轨摘要（解决“起终点不在屏但行军线横穿屏幕”的经典 AOI 难题）。
 */
@Serializable
data class SlgLineOverlay(
    val troopId: Long,
    val ownerPlayerId: Long,
    val guildId: Long,
    val marchType: Int,
    val lineStyle: Int,
    val departTimeMs: Long,
    val arriveTimeMs: Long,
    val waypoints: List<SlgTilePoint>,
)
