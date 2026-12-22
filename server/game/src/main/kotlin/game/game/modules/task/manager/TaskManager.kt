package game.game.modules.task.manager

import game.common.constant.GameConstants
import game.common.db.DbPlayer
import game.common.db.model.TaskInfo
import game.common.db.model.TaskProgress
import game.common.modules.task.config.TaskConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.xls.EGameType
import game.common.xls.TaskConfig
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.event.model.TaskTypeCountEventData
import game.game.modules.task.enums.EnumTaskOwner
import game.game.modules.task.enums.EnumTaskRefreshType
import game.game.modules.task.enums.EnumTaskStatus
import game.game.modules.task.model.TaskCycle
import game.proto.ErrorCode
import game.proto.TaskClaimKind
import game.proto.TaskClaimReq
import java.time.Instant

/**
 * 任务核心领域管理器：周期刷新、任务初始化、计数推进、状态重算与奖励领取。
 */
object TaskManager : IService {
    private val taskEventTypeManager: TaskEventTypeManager
        get() = SingletonFactory.getInst(TaskEventTypeManager::class.java)

    private val taskCalCountManager: TaskCalCountManager
        get() = SingletonFactory.getInst(TaskCalCountManager::class.java)

    /** 按归属读取刷新类型并计算指定时间所属周期。 */
    fun cycleAt(taskOwner: Int, millis: Long): TaskCycle {
        val refreshType = TaskConfigModule.getRefreshTypeByOwner(taskOwner)
        return EnumTaskRefreshType.requireFromRefreshType(refreshType).cycleAt(millis)
    }

    /** 读取玩家指定归属下的当前任务存档（如尚未初始化返回空结构）。 */
    fun getTaskProgress(profile: DbPlayer, taskOwner: Int): TaskProgress {
        return profile.tasks[taskOwner] ?: TaskProgress()
    }

    /**
     * 刷新玩家所有归属的任务状态：依据刷新类型重置过期周期、补建配置新增任务，并重算所有状态型任务。
     */
    fun refreshPlayerAllTask(profile: DbPlayer, nowMillis: Long): DbPlayer {
        // 1. 遍历全部任务归属，按刷新周期重置过期数据或补建热更新新增的配置任务
        val owner2ProgressMap = LinkedHashMap<Int, TaskProgress>(profile.tasks)
        var changedFlag = false

        for (taskOwnerEnum in EnumTaskOwner.entries) {
            val taskOwner = taskOwnerEnum.owner
            val refreshType = TaskConfigModule.getRefreshTypeByOwner(taskOwner)
            val refreshRule = EnumTaskRefreshType.requireFromRefreshType(refreshType)
            val currentCycle = refreshRule.cycleAt(nowMillis)
            val storedProgress = owner2ProgressMap[taskOwner]
            val enabledTasks = TaskConfigModule.getEnabledTasksByOwner(taskOwner)

            val needReset = storedProgress == null ||
                (refreshRule.periodResetFlag && storedProgress.periodStart != currentCycle.periodStart)
            if (needReset) {
                val initialTaskMap = LinkedHashMap<Int, TaskInfo>(enabledTasks.size)
                for (taskConfig in enabledTasks) {
                    initialTaskMap[taskConfig.taskId] = createTaskInfo(taskConfig)
                }
                owner2ProgressMap[taskOwner] = TaskProgress(
                    periodStart = currentCycle.periodStart,
                    tasks = initialTaskMap,
                )
                changedFlag = true
            } else {
                val mergedTaskMap = LinkedHashMap<Int, TaskInfo>(storedProgress.tasks)
                var addedTaskFlag = false
                for (taskConfig in enabledTasks) {
                    if (!mergedTaskMap.containsKey(taskConfig.taskId)) {
                        mergedTaskMap[taskConfig.taskId] = createTaskInfo(taskConfig)
                        addedTaskFlag = true
                    }
                }
                if (addedTaskFlag) {
                    owner2ProgressMap[taskOwner] = storedProgress.copy(tasks = mergedTaskMap)
                    changedFlag = true
                }
            }
        }

        val workingProfile = if (changedFlag) {
            profile.copy(tasks = owner2ProgressMap.toMap())
        } else {
            profile
        }

        // 2. 重算所有进行中的状态型任务进度并检查是否达标转为可领取
        var recalculatedFlag = false
        for (taskOwnerEnum in EnumTaskOwner.entries) {
            val taskOwner = taskOwnerEnum.owner
            val ownerProgress = owner2ProgressMap.getValue(taskOwner)
            val updatedTaskMap = LinkedHashMap<Int, TaskInfo>(ownerProgress.tasks)
            var ownerChangedFlag = false

            for ((taskId, taskInfo) in ownerProgress.tasks) {
                val taskConfig = TaskConfigModule.getTaskById(taskId)
                if (taskConfig == null || !taskConfig.enabled || taskConfig.taskOwner != taskInfo.taskOwner) {
                    continue
                }
                if (taskInfo.status != EnumTaskStatus.IN_PROGRESS.value) {
                    continue
                }
                var nextProgress = taskInfo.progress
                val stateCenter = taskEventTypeManager.getTaskStateCenterByTaskType(taskConfig.taskType)
                if (stateCenter != null) {
                    val stateValue = stateCenter.calCount.calTaskCount(
                        taskCalCountManager,
                        workingProfile,
                        taskOwner,
                        taskConfig.taskTarget,
                    )
                    nextProgress = taskEventTypeManager.updateProgress(taskConfig.taskType, nextProgress, stateValue)
                }
                val nextStatus = resolveTaskStatus(taskConfig, nextProgress, taskInfo.status)
                if (nextProgress != taskInfo.progress || nextStatus != taskInfo.status) {
                    updatedTaskMap[taskId] = taskInfo.copy(progress = nextProgress, status = nextStatus)
                    ownerChangedFlag = true
                }
            }

            if (ownerChangedFlag) {
                owner2ProgressMap[taskOwner] = ownerProgress.copy(tasks = updatedTaskMap)
                recalculatedFlag = true
            }
        }

        // 3. 仅在存在重置、新增或重算变化时生成并返回新的玩家主档副本
        if (!changedFlag && !recalculatedFlag) {
            return profile
        }
        return workingProfile.copy(tasks = owner2ProgressMap.toMap())
    }

    /**
     * 对局结算前置状态记录：校验有效性、按终局时间匹配周期并去重 replayId，记录有效对局日期位图。
     * 返回更新后的玩家主档与本次允许推进任务的归属集合。
     */
    fun recordSettlementMeta(
        profile: DbPlayer,
        eventData: PlayerGameSettledEventData,
    ): Pair<DbPlayer, Set<Int>> {
        // 1. 校验对局资格、刷新全任务周期并计算终局所属星期位掩码
        if (!eventData.isEligible()) {
            return profile to emptySet()
        }
        val refreshedProfile = refreshPlayerAllTask(profile, eventData.nowMillis)
        val endedDay = Instant.ofEpochMilli(eventData.endedAtMillis)
            .atZone(GameConstants.GAME_ZONE)
            .toLocalDate()
        val dayBit = 1 shl endedDay.dayOfWeek.ordinal

        val owner2ProgressMap = LinkedHashMap<Int, TaskProgress>(refreshedProfile.tasks)
        val eligibleOwnerSet = LinkedHashSet<Int>()

        // 2. 遍历各任务归属，校验事件处于当前周期且未重复计入，写入去重键与日期位图
        for (taskOwnerEnum in EnumTaskOwner.entries) {
            val taskOwner = taskOwnerEnum.owner
            if (!isEventInCurrentCycle(taskOwner, eventData.endedAtMillis, eventData.nowMillis)) {
                continue
            }
            val ownerProgress = owner2ProgressMap.getValue(taskOwner)
            val alreadyCounted = eventData.dedupKey in ownerProgress.gameReplayKeys ||
                (eventData.gameType == EGameType.gomoku && eventData.replayId in ownerProgress.replayIds)
            if (alreadyCounted) {
                continue
            }
            val nextReplayIds = if (eventData.gameType == EGameType.gomoku) {
                ownerProgress.replayIds + eventData.replayId
            } else {
                ownerProgress.replayIds
            }
            owner2ProgressMap[taskOwner] = ownerProgress.copy(
                playedDayMask = ownerProgress.playedDayMask or dayBit,
                replayIds = nextReplayIds,
                gameReplayKeys = ownerProgress.gameReplayKeys + eventData.dedupKey,
            )
            eligibleOwnerSet.add(taskOwner)
        }

        // 3. 返回更新后的主档及本次允许推进的任务归属集合
        if (eligibleOwnerSet.isEmpty()) {
            return refreshedProfile to emptySet()
        }
        return refreshedProfile.copy(tasks = owner2ProgressMap.toMap()) to eligibleOwnerSet
    }

    /**
     * 消费统一任务变化事件：刷新周期后推进匹配的计数型或状态型任务进度，并检查完成状态。
     */
    fun onTaskTypeCount(
        profile: DbPlayer,
        eventData: TaskTypeCountEventData,
        nowMillis: Long,
    ): DbPlayer {
        // 1. 校验事件参数合法性并先执行全任务周期刷新
        if (eventData.count < 0L || !taskEventTypeManager.isRegisteredTaskType(eventData.taskType)) {
            throw IllegalArgumentException("任务变化事件无效：taskType=${eventData.taskType}, count=${eventData.count}")
        }
        val refreshedProfile = refreshPlayerAllTask(profile, nowMillis)
        val stateCenter = taskEventTypeManager.getTaskStateCenterByTaskType(eventData.taskType)
        val owner2ProgressMap = LinkedHashMap<Int, TaskProgress>(refreshedProfile.tasks)

        // 2. 预计算全部匹配候选任务的新进度，避免部分写入后再发生异常
        // 先完成全部候选任务的新进度计算，避免部分更新后再因溢出中断。
        val owner2CandidateProgressMap = LinkedHashMap<Int, MutableMap<Int, Long>>()
        for (taskOwnerEnum in EnumTaskOwner.entries) {
            val taskOwner = taskOwnerEnum.owner
            val targetOwnerSet = eventData.targetOwnerSet
            if (targetOwnerSet != null && taskOwner !in targetOwnerSet) {
                continue
            }
            if (!isEventInCurrentCycle(taskOwner, eventData.eventTimeMillis, nowMillis)) {
                continue
            }
            val ownerProgress = owner2ProgressMap[taskOwner] ?: continue
            for ((taskId, taskInfo) in ownerProgress.tasks) {
                val taskConfig = TaskConfigModule.getTaskById(taskId)
                if (taskConfig == null || !taskConfig.enabled || taskConfig.taskOwner != taskInfo.taskOwner) {
                    continue
                }
                if (taskInfo.status != EnumTaskStatus.IN_PROGRESS.value) {
                    continue
                }
                if (taskConfig.taskType != eventData.taskType) {
                    continue
                }
                if (stateCenter == null && taskConfig.taskTarget != 0 && taskConfig.taskTarget != eventData.taskTarget) {
                    continue
                }
                val newValue = if (stateCenter != null) {
                    stateCenter.calCount.calTaskCount(
                        taskCalCountManager,
                        refreshedProfile,
                        taskOwner,
                        taskConfig.taskTarget,
                    )
                } else {
                    eventData.count
                }
                val nextProgress = taskEventTypeManager.updateProgress(
                    taskConfig.taskType,
                    taskInfo.progress,
                    newValue,
                )
                owner2CandidateProgressMap
                    .computeIfAbsent(taskOwner) { LinkedHashMap() }[taskId] = nextProgress
            }
        }

        // 3. 批量应用新进度与达标状态，并按是否变更决定返回新主档
        var changedFlag = false
        for ((taskOwner, taskId2NextProgressMap) in owner2CandidateProgressMap) {
            val ownerProgress = owner2ProgressMap.getValue(taskOwner)
            val updatedTaskMap = LinkedHashMap<Int, TaskInfo>(ownerProgress.tasks)
            var ownerChangedFlag = false

            for ((taskId, nextProgress) in taskId2NextProgressMap) {
                val taskInfo = updatedTaskMap.getValue(taskId)
                val taskConfig = checkNotNull(TaskConfigModule.getTaskById(taskId))
                val nextStatus = resolveTaskStatus(taskConfig, nextProgress, taskInfo.status)
                if (nextProgress != taskInfo.progress || nextStatus != taskInfo.status) {
                    updatedTaskMap[taskId] = taskInfo.copy(progress = nextProgress, status = nextStatus)
                    ownerChangedFlag = true
                }
            }

            if (ownerChangedFlag) {
                owner2ProgressMap[taskOwner] = ownerProgress.copy(tasks = updatedTaskMap)
                changedFlag = true
            }
        }

        if (!changedFlag) {
            return refreshedProfile
        }
        return refreshedProfile.copy(tasks = owner2ProgressMap.toMap())
    }

    /**
     * 领取单条任务、单个活跃度档位或当前页全部可领取奖励。
     */
    fun claim(profile: DbPlayer, taskClaimReq: TaskClaimReq, nowMillis: Long): Pair<ErrorCode, DbPlayer> {
        // 1. 刷新周期并校验请求的周期归属、周期起点与领取类型合法性
        val taskOwnerEnum = EnumTaskOwner.fromPeriod(taskClaimReq.period)
            ?: return ErrorCode.ErrInvalidParam to profile
        val taskOwner = taskOwnerEnum.owner
        val refreshedProfile = refreshPlayerAllTask(profile, nowMillis)
        val currentCycle = cycleAt(taskOwner, nowMillis)
        val expectedPeriodStart = currentCycle.periodStart?.toString() ?: ""

        if (taskClaimReq.periodStart != expectedPeriodStart) {
            return ErrorCode.TaskPeriodExpired to refreshedProfile
        }
        val claimAll = taskClaimReq.kind == TaskClaimKind.TaskClaimAll
        val validKind = claimAll ||
            taskClaimReq.kind == TaskClaimKind.TaskClaimItem ||
            taskClaimReq.kind == TaskClaimKind.TaskClaimTier
        if (!validKind || (claimAll && taskClaimReq.rewardId != 0)) {
            return ErrorCode.ErrInvalidParam to refreshedProfile
        }

        // 2. 筛选本次可领取的任务项与活跃度档位，并校验活跃度及欢乐豆不溢出
        val ownerProgress = refreshedProfile.tasks[taskOwner]
            ?: return ErrorCode.TaskRewardUnavailable to refreshedProfile
        val enabledTasks = TaskConfigModule.getEnabledTasksByOwner(taskOwner)
        val activityTiers = TaskConfigModule.getActivityTiersByOwner(taskOwner)

        val claimableTasks = enabledTasks.filter { taskConfig ->
            val matchRequest = claimAll ||
                (taskClaimReq.kind == TaskClaimKind.TaskClaimItem && taskConfig.taskId == taskClaimReq.rewardId)
            val taskInfo = ownerProgress.tasks[taskConfig.taskId]
            matchRequest && taskInfo != null && taskInfo.status == EnumTaskStatus.CLAIMABLE.value
        }

        val addedActivity = claimableTasks.sumOf { it.activity.toLong() }
        if (ownerProgress.activity.toLong() + addedActivity > Int.MAX_VALUE) {
            return ErrorCode.ErrInvalidParam to refreshedProfile
        }
        val nextActivity = ownerProgress.activity + addedActivity.toInt()

        val claimableTiers = activityTiers.filter { tierConfig ->
            val matchRequest = claimAll ||
                (taskClaimReq.kind == TaskClaimKind.TaskClaimTier && tierConfig.tierId == taskClaimReq.rewardId)
            matchRequest &&
                tierConfig.tierId !in ownerProgress.claimedTiers &&
                nextActivity >= tierConfig.threshold
        }

        if (claimableTasks.isEmpty() && claimableTiers.isEmpty()) {
            return ErrorCode.TaskRewardUnavailable to refreshedProfile
        }

        val addedBeans = claimableTasks.sumOf { it.beans.toLong() } + claimableTiers.sumOf { it.beans.toLong() }
        if (refreshedProfile.beans > Long.MAX_VALUE - addedBeans) {
            return ErrorCode.ErrInvalidParam to refreshedProfile
        }

        // 3. 标记任务完成、记录已领档位与新活跃度，并发放欢乐豆奖励返回新主档
        val updatedTaskMap = LinkedHashMap<Int, TaskInfo>(ownerProgress.tasks)
        for (taskConfig in claimableTasks) {
            val taskInfo = updatedTaskMap.getValue(taskConfig.taskId)
            updatedTaskMap[taskConfig.taskId] = taskInfo.copy(status = EnumTaskStatus.DONE.value)
        }

        val updatedProgress = ownerProgress.copy(
            tasks = updatedTaskMap,
            activity = nextActivity,
            claimedTiers = ownerProgress.claimedTiers + claimableTiers.map { it.tierId },
        )
        val owner2ProgressMap = LinkedHashMap<Int, TaskProgress>(refreshedProfile.tasks)
        owner2ProgressMap[taskOwner] = updatedProgress

        return ErrorCode.ErrOk to refreshedProfile.withBeans(refreshedProfile.beans + addedBeans).copy(
            tasks = owner2ProgressMap.toMap(),
        )
    }

    private fun isEventInCurrentCycle(taskOwner: Int, eventTimeMillis: Long, nowMillis: Long): Boolean {
        val refreshType = TaskConfigModule.getRefreshTypeByOwner(taskOwner)
        val refreshRule = EnumTaskRefreshType.requireFromRefreshType(refreshType)
        if (!refreshRule.periodResetFlag) {
            return true
        }
        return refreshRule.cycleAt(eventTimeMillis).periodStart == refreshRule.cycleAt(nowMillis).periodStart
    }

    private fun createTaskInfo(taskConfig: TaskConfig): TaskInfo {
        return TaskInfo(
            taskId = taskConfig.taskId,
            taskOwner = taskConfig.taskOwner,
            progress = 0L,
            status = EnumTaskStatus.IN_PROGRESS.value,
        )
    }

    private fun resolveTaskStatus(taskConfig: TaskConfig, progress: Long, currentStatus: Int): Int {
        if (currentStatus == EnumTaskStatus.IN_PROGRESS.value &&
            taskEventTypeManager.isComplete(taskConfig.taskType, progress, taskConfig.targetNum.toLong())
        ) {
            return EnumTaskStatus.CLAIMABLE.value
        }
        return currentStatus
    }
}
