package game.center.modules.ddzmatch.actor
import game.center.modules.ddzmatch.model.DdzMatchEntry
import game.common.actor.ActorStateBase

/**
 * DdzMatchActor 运行时状态：按场次维护 3 人 FIFO 等待队列及玩家所属场次索引。
 */
class DdzMatchActorState(
    val tierId2MatchQueueMap: MutableMap<Int, LinkedHashMap<Long, DdzMatchEntry>> = LinkedHashMap(),
    val playerId2TierIdMap: MutableMap<Long, Int> = LinkedHashMap(),
) : ActorStateBase<DdzMatchActorId>
