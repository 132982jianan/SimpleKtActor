package game.common.db.model

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/** 玩家单个任务归属（日/周等）的任务进度、活跃度与周期状态。 */
@Serializable
data class TaskProgress(
    @Contextual val periodStart: LocalDate? = null,
    val tasks: Map<Int, TaskInfo> = emptyMap(),
    val activity: Int = 0,
    val claimedTiers: Set<Int> = emptySet(),
    val playedDayMask: Int = 0,
    val replayIds: Set<Long> = emptySet(),
    val gameReplayKeys: Set<String> = emptySet(),
)
