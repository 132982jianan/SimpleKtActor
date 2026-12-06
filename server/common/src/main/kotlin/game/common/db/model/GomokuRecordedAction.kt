package game.common.db.model

import kotlinx.serialization.Serializable

/**
 * 五子棋棋谱单步动作记录。
 */
@Serializable
data class GomokuRecordedAction(val kind: Int, val color: Int, val x: Int = 0, val y: Int = 0)
