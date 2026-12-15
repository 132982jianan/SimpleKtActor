package game.common.db.model.slg

import kotlinx.serialization.Serializable

/**
 * SLG 大地图坐标书签数据。
 */
@Serializable
data class SlgBookmarkData(
    val id: String,
    val label: String,
    val mapId: Int,
    val x: Int,
    val y: Int,
    val tag: Int = 1,
)
