package game.center.modules.ballmatch.actor

import game.center.modules.ballmatch.model.BallMatchEntry
import game.common.actor.ActorStateBase
import kotlinx.coroutines.Job

/*
 功能：球球大作战匹配队列单例 Actor 运行时状态。
 */
class BallMatchActorState(
    val tierId2QueueMap: LinkedHashMap<Int, LinkedHashMap<Long, BallMatchEntry>> = linkedMapOf(),
    val playerId2TierIdMap: LinkedHashMap<Long, Int> = linkedMapOf(),
    val tierId2CountdownJobMap: LinkedHashMap<Int, Job> = linkedMapOf(),
    val tierId2CheckSeqMap: LinkedHashMap<Int, Long> = linkedMapOf(),
    val tierId2OpenAtMsMap: LinkedHashMap<Int, Long> = linkedMapOf(),
    var nextRoomNodeIndex: Int = 0,
) : ActorStateBase<BallMatchActorId>
