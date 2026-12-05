package game.room.modules.mj.model

import game.proto.MjClaimWindowKind

/**
 * 当前并发响应窗口状态（触发类型、来源座位、目标牌、待决与已提交表态映射）。
 */
data class MjClaimWindowState(
    val windowKind: MjClaimWindowKind,
    val sourceSeat: Int,
    val targetTile: Int,
    val isHaiDiCandidate: Boolean,
    val isDiHuCandidate: Boolean,
    val seat2OptionMap: Map<Int, MjClaimOption>,
    val seat2SubmittedMap: MutableMap<Int, MjSubmittedClaim> = LinkedHashMap(),
    var windowDeadlineNano: Long = 0L,
) {
    fun pendingSeats(): List<Int> {
        return seat2OptionMap.keys.filter { it !in seat2SubmittedMap }
    }

    fun remainingWindowMillis(): Long {
        if (windowDeadlineNano <= 0L) {
            return 0L
        }
        val remainNano = windowDeadlineNano - System.nanoTime()
        return if (remainNano <= 0L) {
            0L
        } else {
            remainNano / 1_000_000L
        }
    }
}
