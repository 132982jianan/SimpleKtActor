package game.room.modules.room.model

import game.common.db.model.RecordedAction
import game.common.actor.ActorStateBase
import game.proto.ChatMessage
import game.proto.PieceColor
import game.common.modules.room.config.RoomConfigModule

/*
 功能：RoomActor 纯内存对局状态数据模型（不入 MongoDB，双方离线亦持续保留直至终局）。
 */
data class RoomActorState(
    val roomId: Long,
    val replayId: Long,
    val board: GomokuBoard = GomokuBoard(RoomConfigModule.boardSize),
    val playerId2RoomPlayerStateMap: MutableMap<Long, RoomPlayerState> = linkedMapOf(),
    var currentTurn: PieceColor = PieceColor.PieceBlack,
    var finished: Boolean = false,
    var pendingDrawOfferBy: Long? = null,
    val replayActions: MutableList<RecordedAction> = mutableListOf(),
    val recentChats: ArrayDeque<ChatMessage> = ArrayDeque(),
) : ActorStateBase<RoomActorId> {

    /*
     功能：查询指定玩家的对局对手状态。
     */
    fun opponentOf(playerId: Long): RoomPlayerState? {
        return playerId2RoomPlayerStateMap.values.firstOrNull { it.playerId != playerId }
    }
}
