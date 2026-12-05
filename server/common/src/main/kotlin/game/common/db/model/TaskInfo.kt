package game.common.db.model

import kotlinx.serialization.Serializable

/** 单条任务存档，保存进度与状态；目标、条件与奖励直接读取 TaskConfig。 */
@Serializable
data class TaskInfo(
    val taskId: Int,
    val taskOwner: Int,
    val progress: Long = 0L,
    val status: Int = 1,
)
