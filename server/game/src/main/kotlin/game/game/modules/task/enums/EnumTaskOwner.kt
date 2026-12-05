package game.game.modules.task.enums

import game.common.xls.ETaskOwner
import game.proto.TaskPeriod

/** 任务归属元数据，负责桥接配置表 ETaskOwner 与客户端协议 TaskPeriod。 */
enum class EnumTaskOwner(
    val owner: Int,
    val period: TaskPeriod,
) {
    DAY(ETaskOwner.day, TaskPeriod.TaskDaily),
    WEEK(ETaskOwner.week, TaskPeriod.TaskWeekly);

    companion object {
        private val owner2EnumMap: Map<Int, EnumTaskOwner> = entries.associateBy { it.owner }
        private val period2EnumMap: Map<TaskPeriod, EnumTaskOwner> = entries.associateBy { it.period }

        fun fromOwner(owner: Int): EnumTaskOwner? {
            return owner2EnumMap[owner]
        }

        fun fromPeriod(period: TaskPeriod): EnumTaskOwner? {
            return period2EnumMap[period]
        }
    }
}
