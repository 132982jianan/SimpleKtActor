package game.center.modules.mjmatch.actor
import game.center.modules.mjmatch.model.MjMatchEntry
import game.common.actor.ActorStateBase

/**
 * Center 经典麻将匹配队列运行时状态（按场次维护 FIFO 队列）。
 */
class MjMatchActorState(
    val tierId2MatchQueueMap: LinkedHashMap<Int, LinkedHashMap<Long, MjMatchEntry>> = LinkedHashMap(),
    val playerId2TierIdMap: LinkedHashMap<Long, Int> = LinkedHashMap(),
) : ActorStateBase<MjMatchActorId>
