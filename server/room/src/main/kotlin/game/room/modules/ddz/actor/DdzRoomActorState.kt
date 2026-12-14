package game.room.modules.ddz.actor
import game.room.modules.ddz.model.DdzRoomPlayerState
import game.room.modules.ddz.model.DdzTurnState
import game.common.actor.Actor
import game.common.actor.ActorStateBase
import game.common.db.model.DdzRecordedAction
import game.proto.ChatMessage
import kotlinx.coroutines.Job

/**
 * 斗地主纯内存房间 Actor 状态（不落库，终局时归档 DbDdzReplay 并销毁）。
 */
class DdzRoomActorState(
    val roomId: Long,
    val replayId: Long,
    val tierId: Int,
    val tierName: String,
    val baseScore: Long,
    val maxMultiplier: Int,
    val scoreWinDelta: Int,
    val scoreLoseDelta: Int,
    val seat2PlayerStateMap: LinkedHashMap<Int, DdzRoomPlayerState> = LinkedHashMap(),
    val playerId2SeatMap: LinkedHashMap<Long, Int> = LinkedHashMap(),
    val bottomCards: MutableList<Int> = mutableListOf(),
    val turnState: DdzTurnState = DdzTurnState(),
    val recentChats: ArrayDeque<ChatMessage> = ArrayDeque(),
    val replayActions: MutableList<DdzRecordedAction> = mutableListOf(),
    var turnTimerJob: Job? = null,
    var finished: Boolean = false,
) : ActorStateBase<DdzRoomActorId> {
    fun getPlayerBySeat(seat: Int): DdzRoomPlayerState? {
        return seat2PlayerStateMap[seat]
    }

    fun getPlayerById(playerId: Long): DdzRoomPlayerState? {
        val seat = playerId2SeatMap[playerId] ?: return null
        return seat2PlayerStateMap[seat]
    }

    fun orderedPlayers(): List<DdzRoomPlayerState> {
        return (0..2).mapNotNull { seat2PlayerStateMap[it] }
    }

    fun cancelTurnTimer() {
        turnTimerJob?.cancel()
        turnTimerJob = null
    }
}
