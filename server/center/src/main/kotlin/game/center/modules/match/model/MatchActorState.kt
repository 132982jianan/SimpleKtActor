package game.center.modules.match.model

import game.common.actor.ActorStateBase

/*
 功能：MatchActor 串行维护的 FIFO 匹配队列状态数据模型。
 */
data class MatchActorState(
    val playerId2MatchEntryMap: LinkedHashMap<Long, MatchEntry> = LinkedHashMap(),
) : ActorStateBase<MatchActorId>
