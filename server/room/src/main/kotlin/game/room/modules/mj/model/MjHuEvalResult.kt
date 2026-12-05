package game.room.modules.mj.model

import game.proto.MjFanItem
import game.proto.MjFanType

/**
 * 胡牌番型评估结果（命中番型明细列表、累计总番数与封顶后最终倍数）。
 */
data class MjHuEvalResult(
    val fans: List<MjFanItem>,
    val totalFan: Int,
    val finalMultiplier: Int,
) {
    companion object {
        fun empty(): MjHuEvalResult {
            return MjHuEvalResult(
                fans = emptyList(),
                totalFan = 0,
                finalMultiplier = 0,
            )
        }

        fun buildFanItem(fanType: MjFanType, fanCount: Int, count: Int = 1): MjFanItem {
            return MjFanItem.newBuilder()
                .setFanType(fanType)
                .setFanCount(fanCount)
                .setCount(count)
                .build()
        }
    }
}
