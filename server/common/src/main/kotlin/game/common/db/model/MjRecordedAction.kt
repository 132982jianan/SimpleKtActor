package game.common.db.model

import kotlinx.serialization.Serializable

/**
 * 经典麻将回放单步动作记录。
 */
@Serializable
data class MjRecordedAction(
    val kind: Int,
    val seat: Int,
    val tile: Int = -1,
    val meldTiles: List<Int> = emptyList(),
    val fromSeat: Int = -1,
    val autoTrustee: Boolean = false,
    val wallRemainAfter: Int = 0,
)
