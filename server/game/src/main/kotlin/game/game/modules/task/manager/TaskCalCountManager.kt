package game.game.modules.task.manager

import game.common.db.DbPlayer
import game.common.service.IService

/**
 * 状态型任务实时计算管理器，在 EnumTaskStateCenter 中通过方法引用调用。
 */
class TaskCalCountManager : IService {
    /** 计算指定归属周期内不同日期完成有效对局的天数。 */
    fun playedDistinctDayCount(profile: DbPlayer, taskOwner: Int, taskTarget: Int): Long {
        val taskProgress = profile.tasks[taskOwner] ?: return 0L
        return taskProgress.playedDayMask.countOneBits().toLong()
    }
}
