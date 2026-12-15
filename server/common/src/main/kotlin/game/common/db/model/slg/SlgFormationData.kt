package game.common.db.model.slg

import kotlinx.serialization.Serializable

/**
 * SLG 英雄带兵预设编队数据。
 */
@Serializable
data class SlgFormationData(
    val slotIndex: Int,
    val name: String,
    val heroIds: List<Int> = emptyList(),
    val unitId2CountMap: Map<Int, Int> = emptyMap(),
)
