package game.center.modules.gomokumatch.actor
import game.center.modules.gomokumatch.model.GomokuMatchEntry
import game.common.actor.ActorStateBase

/*
 功能：GomokuMatchActor 串行维护的 FIFO 五子棋匹配队列状态数据模型。
 */
data class GomokuMatchActorState(
    val playerId2MatchEntryMap: LinkedHashMap<Long, GomokuMatchEntry> = LinkedHashMap(),
) : ActorStateBase<GomokuMatchActorId>
