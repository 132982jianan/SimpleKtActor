package game.common.db.model.slg

import kotlinx.serialization.Serializable

/**
 * SLG 内城建筑持久化状态。
 */
@Serializable
data class SlgBuildingData(
    val buildingType: Int,
    val level: Int = 1,
    val lastCollectAtMs: Long = 0L,
)
