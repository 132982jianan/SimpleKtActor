package game.room.modules.mj.actor
import game.room.modules.mj.model.MjClaimWindowState
import game.room.modules.mj.model.MjRoomPlayerState
import game.common.actor.ActorStateBase
import game.common.db.model.MjRecordedAction
import game.proto.ChatMessage
import game.proto.MjPhase
import kotlinx.coroutines.Job

/**
 * 四人经典大众麻将纯内存牌桌完整运行时状态（仅在 MjRoomActor 单线程邮箱内修改）。
 */
class MjRoomActorState(
    val roomId: Long,
    val replayId: Long,
    val tierId: Int,
    val tierName: String,
    val baseScore: Long,
    val maxMultiplier: Int,
    val scoreWinDelta: Int,
    val scoreLoseDelta: Int,
    var dealerSeat: Int = 0,
    var phase: MjPhase = MjPhase.MjPhaseWaitDiscard,
    val wallTiles: MutableList<Int> = ArrayList(136),
    var wallHeadIndex: Int = 0,
    var wallTailIndex: Int = 135,
    var initialWallCount: Int = 83,
    var currentTurnSeat: Int = 0,
    var lastDiscardSeat: Int = -1,
    var lastDiscardTile: Int = -1,
    var gangDrawFlag: Boolean = false,
    var lastWallTileDrawnFlag: Boolean = false,
    var anyMeldOccurred: Boolean = false,
    var totalDiscardCount: Int = 0,
    var turnSeq: Int = 0,
    var turnDeadlineNano: Long = 0L,
    var claimWindow: MjClaimWindowState? = null,
    val seat2PlayerStateMap: MutableMap<Int, MjRoomPlayerState> = LinkedHashMap(),
    val playerId2SeatMap: MutableMap<Long, Int> = LinkedHashMap(),
    val replayActions: MutableList<MjRecordedAction> = ArrayList(256),
    val recentChats: ArrayDeque<ChatMessage> = ArrayDeque(),
    var turnTimerJob: Job? = null,
    var finished: Boolean = false,
) : ActorStateBase<MjRoomActorId> {
    val wallRemainCount: Int
        get() = (wallTailIndex - wallHeadIndex + 1).coerceAtLeast(0)

    fun drawFromHead(): Int? {
        if (wallHeadIndex > wallTailIndex) {
            return null
        }
        val tile = wallTiles[wallHeadIndex]
        wallHeadIndex += 1
        return tile
    }

    fun drawFromTail(): Int? {
        if (wallHeadIndex > wallTailIndex) {
            return null
        }
        val tile = wallTiles[wallTailIndex]
        wallTailIndex -= 1
        return tile
    }

    fun getPlayerBySeat(seat: Int): MjRoomPlayerState? = seat2PlayerStateMap[seat]

    fun getPlayerById(playerId: Long): MjRoomPlayerState? {
        val seat = playerId2SeatMap[playerId] ?: return null
        return seat2PlayerStateMap[seat]
    }

    fun orderedPlayers(): List<MjRoomPlayerState> {
        return (0..3).mapNotNull { seat2PlayerStateMap[it] }
    }

    fun remainingTurnMillis(): Long {
        val activeWindow = claimWindow
        if (activeWindow != null && (phase == MjPhase.MjPhaseClaimWindow || phase == MjPhase.MjPhaseQiangGangWindow)) {
            return activeWindow.remainingWindowMillis()
        }
        if (turnDeadlineNano <= 0L) {
            return 0L
        }
        val remainNano = turnDeadlineNano - System.nanoTime()
        return if (remainNano <= 0L) {
            0L
        } else {
            remainNano / 1_000_000L
        }
    }

    fun cancelTurnTimer() {
        turnTimerJob?.cancel()
        turnTimerJob = null
    }
}
