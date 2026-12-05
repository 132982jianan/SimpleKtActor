package game.room.modules.ddz.model

import game.proto.DdzPhase

/**
 * 斗地主当前轮次流转状态与防过期倒计时追踪。
 */
class DdzTurnState(
    var phase: DdzPhase = DdzPhase.DdzPhaseBidding,
    var currentTurnSeat: Int = 0,
    var turnSeq: Int = 0,
    var turnDeadlineNano: Long = 0L,
    var firstBidSeat: Int = 0,
    var bidTurnsCompleted: Int = 0,
    var highestBid: Int = 0,
    var highestBidSeat: Int = -1,
    var redealCount: Int = 0,
    var landlordSeat: Int = -1,
    var multiplier: Int = 1,
    var bombCount: Int = 0,
    var lastPlaySeat: Int = -1,
    var lastPattern: DdzPlayPattern? = null,
    var passCount: Int = 0,
) {
    fun remainingTurnMillis(nowNano: Long = System.nanoTime()): Long {
        if (phase == DdzPhase.DdzPhaseFinished || turnDeadlineNano <= nowNano) {
            return 0L
        }
        return (turnDeadlineNano - nowNano) / 1_000_000L
    }
}
