package game.room.modules.gomoku.actor
import game.room.modules.gomoku.model.GomokuBoard
import game.room.modules.gomoku.model.GomokuRoomPlayerState
import game.common.actor.ActorStateBase
import game.common.db.model.GomokuRecordedAction
import game.common.modules.gomoku.config.GomokuConfigModule
import game.proto.ChatMessage
import game.proto.GomokuPieceColor

/*
 功能：GomokuRoomActor 纯内存五子棋对局状态数据模型（不入 MongoDB，双方离线亦持续保留直至终局）。
 */
data class GomokuRoomActorState(
    val roomId: Long,
    val replayId: Long,
    val board: GomokuBoard = GomokuBoard(GomokuConfigModule.boardSize),
    val playerId2RoomPlayerStateMap: MutableMap<Long, GomokuRoomPlayerState> = linkedMapOf(),
    var currentTurn: GomokuPieceColor = GomokuPieceColor.GomokuPieceBlack,
    var finished: Boolean = false,
    var pendingDrawOfferBy: Long? = null,
    val replayActions: MutableList<GomokuRecordedAction> = mutableListOf(),
    val recentChats: ArrayDeque<ChatMessage> = ArrayDeque(),
) : ActorStateBase<GomokuRoomActorId> {

    /*
     功能：查询指定玩家的对局对手状态。
     */
    fun opponentOf(playerId: Long): GomokuRoomPlayerState? {
        return playerId2RoomPlayerStateMap.values.firstOrNull { it.playerId != playerId }
    }
}
