package game.common.modules.task.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.EGameType
import game.common.xls.ETaskOwner
import game.common.xls.ETaskRefreshType
import game.common.xls.ETaskType
import game.common.xls.Tables
import game.common.xls.TaskActivityConfig
import game.common.xls.TaskConfig

/** 任务与活跃度奖励配置模块，启动与热重载共用同一套整理和校验逻辑。 */
object TaskConfigModule : IConfigModule {
    private val validOwnerSet = setOf(
        ETaskOwner.day,
        ETaskOwner.week,
    )

    private val validRefreshTypeSet = setOf(
        ETaskRefreshType.none,
        ETaskRefreshType.daily,
        ETaskRefreshType.weekly,
    )

    private val validGameTargetSet = setOf(
        EGameType.all,
        EGameType.gomoku,
        EGameType.ddz,
        EGameType.mahjong,
        EGameType.fishing,
        EGameType.moba,
        EGameType.ball,
    )

    private val gameRelatedTaskTypeSet = setOf(
        ETaskType.play_game_num,
        ETaskType.win_game_num,
        ETaskType.play_distinct_days,
        ETaskType.fish_catch_num,
        ETaskType.fish_boss_kill_num,
        ETaskType.moba_kill_assist_num,
        ETaskType.moba_tower_destroy_num,
        ETaskType.ball_kill_num,
        ETaskType.ball_top3_num,
    )

    private val validTaskTypeSet = setOf(
        ETaskType.play_game_num,
        ETaskType.win_game_num,
        ETaskType.send_gift_num,
        ETaskType.play_distinct_days,
        ETaskType.auction_trade_num,
        ETaskType.fish_catch_num,
        ETaskType.fish_boss_kill_num,
        ETaskType.moba_kill_assist_num,
        ETaskType.moba_tower_destroy_num,
        ETaskType.ball_kill_num,
        ETaskType.ball_top3_num,
    )

    // taskId -> 任务配置
    @Volatile
    var taskId2TaskConfigMap: Map<Int, TaskConfig> = emptyMap()
        private set

    // taskOwner -> 按显示顺序排列的启用任务列表
    @Volatile
    var owner2TaskConfigListMap: Map<Int, List<TaskConfig>> = emptyMap()
        private set

    // taskOwner -> (taskType -> (taskId -> 任务配置))
    @Volatile
    var owner2TaskType2TaskConfigMap: Map<Int, Map<Int, Map<Int, TaskConfig>>> = emptyMap()
        private set

    // taskOwner -> 按所需活跃度升序排列的活跃度档位列表
    @Volatile
    var owner2ActivityConfigListMap: Map<Int, List<TaskActivityConfig>> = emptyMap()
        private set

    // taskOwner -> 刷新类型(ETaskRefreshType)
    @Volatile
    var owner2RefreshTypeMap: Map<Int, Int> = emptyMap()
        private set

    override fun loadConfig(tables: Tables) {
        val taskConfigList = tables.tbTaskConfig.dataList
        val activityConfigList = tables.tbTaskActivityConfig.dataList

        require(taskConfigList.map { it.taskId }.distinct().size == taskConfigList.size) {
            "任务配置存在重复 taskId"
        }
        require(activityConfigList.map { it.tierId }.distinct().size == activityConfigList.size) {
            "活跃度奖励配置存在重复 tierId"
        }

        val taskId2TaskConfigMapTmp = LinkedHashMap<Int, TaskConfig>(taskConfigList.size)
        val owner2RefreshTypeMapTmp = LinkedHashMap<Int, Int>()

        for (taskConfig in taskConfigList) {
            require(
                taskConfig.taskId > 0 &&
                    taskConfig.taskOwner in validOwnerSet &&
                    taskConfig.refreshType in validRefreshTypeSet &&
                    taskConfig.name.isNotBlank() &&
                    taskConfig.taskType in validTaskTypeSet &&
                    taskConfig.taskTarget >= 0 &&
                    (taskConfig.taskType !in gameRelatedTaskTypeSet || taskConfig.taskTarget in validGameTargetSet) &&
                    taskConfig.targetNum > 0 &&
                    taskConfig.beans >= 0 &&
                    taskConfig.activity >= 0,
            ) {
                "任务配置无效：taskId=${taskConfig.taskId}"
            }
            val recordedRefreshType = owner2RefreshTypeMapTmp.putIfAbsent(taskConfig.taskOwner, taskConfig.refreshType)
            if (recordedRefreshType != null) {
                require(recordedRefreshType == taskConfig.refreshType) {
                    "同一任务归属的刷新类型不一致：taskOwner=${taskConfig.taskOwner}, taskId=${taskConfig.taskId}"
                }
            }
            taskId2TaskConfigMapTmp[taskConfig.taskId] = taskConfig
        }

        for (activityConfig in activityConfigList) {
            require(
                activityConfig.tierId > 0 &&
                    activityConfig.taskOwner in validOwnerSet &&
                    activityConfig.refreshType in validRefreshTypeSet &&
                    activityConfig.threshold > 0 &&
                    activityConfig.beans > 0,
            ) {
                "活跃度档位配置无效：tierId=${activityConfig.tierId}"
            }
            val recordedRefreshType = owner2RefreshTypeMapTmp.putIfAbsent(activityConfig.taskOwner, activityConfig.refreshType)
            if (recordedRefreshType != null) {
                require(recordedRefreshType == activityConfig.refreshType) {
                    "活跃度档位与任务归属刷新类型不一致：taskOwner=${activityConfig.taskOwner}, tierId=${activityConfig.tierId}"
                }
            }
        }

        val owner2TaskConfigListMapTmp = LinkedHashMap<Int, List<TaskConfig>>()
        val owner2TaskType2TaskConfigMapTmp = LinkedHashMap<Int, Map<Int, Map<Int, TaskConfig>>>()
        val owner2ActivityConfigListMapTmp = LinkedHashMap<Int, List<TaskActivityConfig>>()

        for (taskOwner in validOwnerSet) {
            val enabledTasks = taskConfigList
                .filter { it.taskOwner == taskOwner && it.enabled }
                .sortedWith(compareBy({ it.sortOrder }, { it.taskId }))
            val activityTiers = activityConfigList
                .filter { it.taskOwner == taskOwner }
                .sortedWith(compareBy({ it.threshold }, { it.tierId }))

            val totalActivity = enabledTasks.sumOf { it.activity.toLong() }
            require(
                totalActivity <= Int.MAX_VALUE &&
                    activityTiers.all { it.threshold <= totalActivity } &&
                    activityTiers.distinctBy { it.threshold }.size == activityTiers.size,
            ) {
                "活跃度档位重复或无法达到：taskOwner=$taskOwner"
            }

            owner2TaskConfigListMapTmp[taskOwner] = enabledTasks
            owner2ActivityConfigListMapTmp[taskOwner] = activityTiers

            val type2TaskMap = LinkedHashMap<Int, MutableMap<Int, TaskConfig>>()
            for (taskConfig in enabledTasks) {
                type2TaskMap.computeIfAbsent(taskConfig.taskType) { LinkedHashMap() }[taskConfig.taskId] = taskConfig
            }
            owner2TaskType2TaskConfigMapTmp[taskOwner] = type2TaskMap.mapValues { (_, taskMap) -> taskMap.toMap() }
        }

        taskId2TaskConfigMap = taskId2TaskConfigMapTmp
        owner2TaskConfigListMap = owner2TaskConfigListMapTmp
        owner2TaskType2TaskConfigMap = owner2TaskType2TaskConfigMapTmp
        owner2ActivityConfigListMap = owner2ActivityConfigListMapTmp
        owner2RefreshTypeMap = owner2RefreshTypeMapTmp
    }

    fun getTaskById(taskId: Int): TaskConfig? {
        return taskId2TaskConfigMap[taskId]
    }

    fun getEnabledTasksByOwner(taskOwner: Int): List<TaskConfig> {
        return owner2TaskConfigListMap[taskOwner] ?: emptyList()
    }

    fun getActivityTiersByOwner(taskOwner: Int): List<TaskActivityConfig> {
        return owner2ActivityConfigListMap[taskOwner] ?: emptyList()
    }

    fun getRefreshTypeByOwner(taskOwner: Int): Int {
        return owner2RefreshTypeMap[taskOwner] ?: ETaskRefreshType.none
    }
}
