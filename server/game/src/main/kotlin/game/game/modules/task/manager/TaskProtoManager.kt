package game.game.modules.task.manager

import game.common.db.DbPlayer
import game.common.modules.gomoku.config.GomokuConfigModule
import game.common.modules.task.config.TaskConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.task.enums.EnumTaskOwner
import game.game.modules.task.enums.EnumTaskStatus
import game.proto.TaskItem
import game.proto.TaskPage
import game.proto.TaskTier

/**
 * 任务协议组装管理器，直接基于玩家主档任务数据与内存配置表组装客户端协议。
 */
object TaskProtoManager : IService {
    private val taskManager: TaskManager
        get() = SingletonFactory.getInst(TaskManager::class.java)

    fun buildAllPages(profile: DbPlayer, nowMillis: Long): List<TaskPage> {
        return EnumTaskOwner.entries.map { taskOwnerEnum ->
            buildPage(profile, taskOwnerEnum, nowMillis)
        }
    }

    fun buildPage(profile: DbPlayer, taskOwnerEnum: EnumTaskOwner, nowMillis: Long): TaskPage {
        val taskOwner = taskOwnerEnum.owner
        val cycle = taskManager.cycleAt(taskOwner, nowMillis)
        val ownerProgress = taskManager.getTaskProgress(profile, taskOwner)
        val enabledTasks = TaskConfigModule.getEnabledTasksByOwner(taskOwner)
        val activityTiers = TaskConfigModule.getActivityTiersByOwner(taskOwner)

        return TaskPage.newBuilder()
            .setPeriod(taskOwnerEnum.period)
            .setPeriodStart(cycle.periodStart?.toString() ?: "")
            .setMinMovesPerPlayer(GomokuConfigModule.taskMinMovesPerPlayer)
            .setExpiresAt(cycle.expiresAt)
            .setActivity(ownerProgress.activity)
            .addAllItems(
                enabledTasks.map { taskConfig ->
                    val taskInfo = ownerProgress.tasks[taskConfig.taskId]
                    val displayProgress = (taskInfo?.progress ?: 0L)
                        .coerceAtMost(taskConfig.targetNum.toLong())
                        .toInt()
                    val claimed = taskInfo?.status == EnumTaskStatus.DONE.value
                    TaskItem.newBuilder()
                        .setTaskId(taskConfig.taskId)
                        .setName(taskConfig.name)
                        .setTarget(taskConfig.targetNum)
                        .setProgress(displayProgress)
                        .setBeans(taskConfig.beans)
                        .setActivity(taskConfig.activity)
                        .setClaimed(claimed)
                        .build()
                },
            )
            .addAllTiers(
                activityTiers.map { tierConfig ->
                    TaskTier.newBuilder()
                        .setTierId(tierConfig.tierId)
                        .setThreshold(tierConfig.threshold)
                        .setBeans(tierConfig.beans)
                        .setClaimed(tierConfig.tierId in ownerProgress.claimedTiers)
                        .build()
                },
            )
            .build()
    }
}
