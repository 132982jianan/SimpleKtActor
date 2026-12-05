package game.common.db.model

import kotlinx.serialization.Serializable

/**
 * 经典麻将回放初始手牌记录（庄 14 张 / 闲 13 张）。
 */
@Serializable
data class MjReplayInitialHand(
    val seat: Int,
    val cards: List<Int>,
)
