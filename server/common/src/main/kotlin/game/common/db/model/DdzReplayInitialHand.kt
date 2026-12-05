package game.common.db.model

import kotlinx.serialization.Serializable

/**
 * 斗地主终局回放某座位初始 17 张起手牌。
 */
@Serializable
data class DdzReplayInitialHand(
    val seat: Int,
    val cards: List<Int>,
)
