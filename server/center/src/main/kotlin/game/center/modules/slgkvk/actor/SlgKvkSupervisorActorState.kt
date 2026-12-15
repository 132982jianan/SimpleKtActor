package game.center.modules.slgkvk.actor

import game.common.actor.ActorStateBase
import game.common.db.DbSlgKvkState
import kotlinx.coroutines.Job

/*
 功能：SlgKvkSupervisorActor 运行时状态，持有持久化赛季状态与周期推进调度句柄。
 */
data class SlgKvkSupervisorActorState(
    var dbState: DbSlgKvkState = DbSlgKvkState(),
    var initialized: Boolean = false,
    var tickSeq: Long = 0L,
    var tickJob: Job? = null,
) : ActorStateBase<SlgKvkSupervisorActorId>
