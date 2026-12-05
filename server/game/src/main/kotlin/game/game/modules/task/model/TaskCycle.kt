package game.game.modules.task.model

import kotlinx.datetime.LocalDate

/** 依据 ETaskRefreshType 计算出的周期起止区间。 */
data class TaskCycle(
    val refreshType: Int,
    val periodStart: LocalDate?,
    val expiresAt: Long,
)
