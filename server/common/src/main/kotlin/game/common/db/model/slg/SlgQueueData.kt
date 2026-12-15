package game.common.db.model.slg

import kotlinx.serialization.Serializable

/**
 * SLG 内城进行中队列持久化数据（建筑升级、科技研发、造兵训练、医院治疗）。
 */
@Serializable
data class SlgQueueData(
    val queueId: String,
    val queueType: Int,
    val targetId: Int,
    val targetLevel: Int,
    val startTimeMs: Long,
    val finishTimeMs: Long,
    val helpCount: Int = 0,
    val maxHelpCount: Int = 5,
    val helpRequested: Boolean = false,
    val batchUnitCounts: Map<Int, Int> = emptyMap(),
)
