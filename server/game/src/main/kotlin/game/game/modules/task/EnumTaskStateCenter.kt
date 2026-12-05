package game.game.modules.task

import game.common.xls.ETaskType
import game.game.modules.event.model.IPlayerEventData
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.task.enums.EnumOperator
import game.game.modules.task.enums.EnumTaskProgressUpdate
import game.game.modules.task.interfaces.ITaskCalCount
import game.game.modules.task.manager.TaskCalCountManager

/**
 * 状态型任务配置枚举：读取玩家当前存档状态重新计算进度，不直接做事件次数累加。
 */
enum class EnumTaskStateCenter(
    val taskType: Int,
    val eventClasses: List<Class<out IPlayerEventData>>,
    val calCount: ITaskCalCount,
    val updateRule: EnumTaskProgressUpdate,
    val enumOperator: EnumOperator,
) {
    // 周期内在 X 个不同日期完成有效对局：读取玩家当前周期内已对局日期位图重算天数。
    PLAY_DISTINCT_DAYS(
        taskType = ETaskType.play_distinct_days,
        eventClasses = listOf(PlayerGameSettledEventData::class.java),
        calCount = ITaskCalCount(TaskCalCountManager::playedDistinctDayCount),
        updateRule = EnumTaskProgressUpdate.MAX,
        enumOperator = EnumOperator.GE,
    ),
}
