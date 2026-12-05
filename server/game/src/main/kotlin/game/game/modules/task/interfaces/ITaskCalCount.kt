package game.game.modules.task.interfaces

import game.common.db.DbPlayer
import game.game.modules.task.manager.TaskCalCountManager

/** 状态型任务计算函数式接口，在 EnumTaskStateCenter 中使用方法引用绑定。 */
fun interface ITaskCalCount {
    fun calTaskCount(
        manager: TaskCalCountManager,
        profile: DbPlayer,
        taskOwner: Int,
        taskTarget: Int,
    ): Long
}
