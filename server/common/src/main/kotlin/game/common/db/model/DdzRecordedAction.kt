package game.common.db.model

import kotlinx.serialization.Serializable

/**
 * 斗地主终局回放单步动作记录。
 */
@Serializable
data class DdzRecordedAction(
    val kind: Int,
    val seat: Int,
    val bidScore: Int = 0,
    val cards: List<Int> = emptyList(),
    val patternType: Int = 0,
    val multiplierAfter: Int = 1,
    val autoTrustee: Boolean = false,
)
