package game.game.modules.task.manager

import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.xls.EGameType
import game.game.modules.event.model.IPlayerEventData
import game.game.modules.event.model.PlayerBallStatsEventData
import game.game.modules.event.model.PlayerFishCaughtEventData
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.event.model.PlayerMobaStatsEventData
import game.game.modules.event.model.TaskTypeCountEventData
import game.game.modules.task.enums.EnumTaskProgressUpdate

/**
 * 业务事件转换管理器：将玩家业务事件统一转换为计数型或状态型任务变化事件。
 */
object TaskCountManager : IService {
    private val taskEventTypeManager: TaskEventTypeManager
        get() = SingletonFactory.getInst(TaskEventTypeManager::class.java)

    /** 提取本次计数型行为增量，并为状态型任务生成重算通知。 */
    fun createTaskTypeCountEventDataList(
        eventData: IPlayerEventData,
        targetOwnerSet: Set<Int>? = null,
    ): List<TaskTypeCountEventData> {
        val taskEventList = ArrayList<TaskTypeCountEventData>()
        val eventClass = eventData.javaClass
        val resolvedTaskTarget = when (eventData) {
            is PlayerGameSettledEventData -> eventData.gameType
            is PlayerFishCaughtEventData -> EGameType.fishing
            is PlayerMobaStatsEventData -> EGameType.moba
            is PlayerBallStatsEventData -> EGameType.ball
            else -> 0
        }

        for (timesCenter in taskEventTypeManager.getTaskTimesCenterListByEventClass(eventClass)) {
            val eventCount = timesCenter.processor(eventData)
            if (eventCount < 0L) {
                throw IllegalArgumentException("任务事件统计增量不能为负：taskType=${timesCenter.eTaskType}, count=$eventCount")
            }
            val taskType = timesCenter.eTaskType
            if (timesCenter.updateRule == EnumTaskProgressUpdate.ADD && eventCount == 0L) {
                continue
            }
            taskEventList.add(
                TaskTypeCountEventData(
                    player = eventData.player,
                    taskType = taskType,
                    taskTarget = resolvedTaskTarget,
                    count = eventCount,
                    eventTimeMillis = eventData.eventTimeMillis,
                    targetOwnerSet = targetOwnerSet,
                ),
            )
        }

        for (stateCenter in taskEventTypeManager.getTaskStateCenterListByEventClass(eventClass)) {
            taskEventList.add(
                TaskTypeCountEventData(
                    player = eventData.player,
                    taskType = stateCenter.taskType,
                    taskTarget = resolvedTaskTarget,
                    count = 0L,
                    eventTimeMillis = eventData.eventTimeMillis,
                    targetOwnerSet = targetOwnerSet,
                ),
            )
        }

        return taskEventList
    }
}
