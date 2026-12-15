package game.common.db.model.slg

import kotlinx.serialization.Serializable

/**
 * SLG 大地图逻辑坐标点。
 */
@Serializable
data class SlgTilePoint(
    val x: Int,
    val y: Int,
)
