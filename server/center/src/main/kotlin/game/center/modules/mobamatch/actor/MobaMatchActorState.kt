package game.center.modules.mobamatch.actor
import game.center.modules.mobamatch.model.MobaMatchEntry
import game.common.actor.ActorStateBase
import kotlinx.coroutines.Job

/**
 * Center MobaMatchActor 内存队列状态（默认严格 10 真人成局，支持配置化超时补 AI 开关）。
 */
class MobaMatchActorState : ActorStateBase<MobaMatchActorId> {
    val queueList: ArrayDeque<MobaMatchEntry> = ArrayDeque()
    val playerId2QueueEntryMap: MutableMap<Long, MobaMatchEntry> = LinkedHashMap()
    var fillCheckSeq: Long = 0L
    var fillCheckJob: Job? = null
}
