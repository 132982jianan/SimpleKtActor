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

    /*
     功能：组装玩家全部任务周期页签的协议列表。
     */
    fun buildAllPages(profile: DbPlayer, nowMillis: Long): List<TaskPage> {
        return EnumTaskOwner.entries.map { taskOwnerEnum ->
            buildPage(profile, taskOwnerEnum, nowMillis)
        }
    }

    /*
     功能：按指定任务归属周期组装单个任务页签及活跃度挡位协议。
     */
    fun buildPage(profile: DbPlayer, taskOwnerEnum: EnumTaskOwner, nowMillis: Long): TaskPage {
        // 1. 计算当前任务周期并读取对应归属的玩家进度、启用任务与活跃度档位配置
        val taskOwner = taskOwnerEnum.owner
        val cycle = taskManager.cycleAt(taskOwner, nowMillis)
        val ownerProgress = taskManager.getTaskProgress(profile, taskOwner)
        val enabledTasks = TaskConfigModule.getEnabledTasksByOwner(taskOwner)
        val activityTiers = TaskConfigModule.getActivityTiersByOwner(taskOwner)

        // 2. 组装页签基础信息、全部任务项展示进度与活跃度档位领取状态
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
