package game.game.modules.task.manager

import game.common.service.IService
import game.game.modules.event.model.IPlayerEventData
import game.game.modules.task.EnumTaskStateCenter
import game.game.modules.task.EnumTaskTimesCenter
import game.game.modules.task.enums.EnumOperator
import game.game.modules.task.enums.EnumTaskProgressUpdate

/**
 * 任务类型注册索引管理器：统一校验并索引计数型与状态型任务配置枚举。
 */
object TaskEventTypeManager : IService {
    // 策划 ETaskType -> 状态型规则枚举
    private val taskType2StateCenterMap: Map<Int, EnumTaskStateCenter>

    // 策划 ETaskType -> 计数型规则枚举
    private val taskType2TimesCenterMap: Map<Int, EnumTaskTimesCenter>

    // 业务事件类 -> 关心的计数型规则列表
    private val eventClass2TimesCenterListMap: Map<Class<out IPlayerEventData>, List<EnumTaskTimesCenter>>

    // 业务事件类 -> 需要重算的状态型规则列表
    private val eventClass2StateCenterListMap: Map<Class<out IPlayerEventData>, List<EnumTaskStateCenter>>

    init {
        val registeredTaskTypes = HashSet<Int>()
        val stateMapTmp = LinkedHashMap<Int, EnumTaskStateCenter>()
        val timesMapTmp = LinkedHashMap<Int, EnumTaskTimesCenter>()
        val event2StateMapTmp = LinkedHashMap<Class<out IPlayerEventData>, MutableList<EnumTaskStateCenter>>()
        val event2TimesMapTmp = LinkedHashMap<Class<out IPlayerEventData>, MutableList<EnumTaskTimesCenter>>()

        for (stateCenter in EnumTaskStateCenter.entries) {
            if (!registeredTaskTypes.add(stateCenter.taskType)) {
                throw IllegalStateException("任务类型重复注册：taskType=${stateCenter.taskType}")
            }
            stateMapTmp[stateCenter.taskType] = stateCenter
            for (eventClass in stateCenter.eventClasses) {
                event2StateMapTmp.computeIfAbsent(eventClass) { ArrayList() }.add(stateCenter)
            }
        }

        for (timesCenter in EnumTaskTimesCenter.entries) {
            if (!registeredTaskTypes.add(timesCenter.eTaskType)) {
                throw IllegalStateException("任务类型重复注册：taskType=${timesCenter.eTaskType}")
            }
            timesMapTmp[timesCenter.eTaskType] = timesCenter
            event2TimesMapTmp.computeIfAbsent(timesCenter.eventClass) { ArrayList() }.add(timesCenter)
        }

        taskType2StateCenterMap = stateMapTmp.toMap()
        taskType2TimesCenterMap = timesMapTmp.toMap()
        eventClass2StateCenterListMap = event2StateMapTmp.mapValues { (_, list) -> list.toList() }
        eventClass2TimesCenterListMap = event2TimesMapTmp.mapValues { (_, list) -> list.toList() }
    }

    /*
     功能：返回所有已注册任务规则关心的玩家事件类集合。
     */
    fun getAllEventClassSet(): Set<Class<out IPlayerEventData>> {
        val allEventClasses = LinkedHashSet<Class<out IPlayerEventData>>()
        allEventClasses.addAll(eventClass2StateCenterListMap.keys)
        allEventClasses.addAll(eventClass2TimesCenterListMap.keys)
        return allEventClasses
    }

    /*
     功能：按事件类型查询需要重新计算进度的状态型任务规则列表。
     */
    fun getTaskStateCenterListByEventClass(eventClass: Class<out IPlayerEventData>): List<EnumTaskStateCenter> {
        return eventClass2StateCenterListMap[eventClass] ?: emptyList()
    }

    /*
     功能：按事件类型查询需要累加进度的计数型任务规则列表。
     */
    fun getTaskTimesCenterListByEventClass(eventClass: Class<out IPlayerEventData>): List<EnumTaskTimesCenter> {
        return eventClass2TimesCenterListMap[eventClass] ?: emptyList()
    }

    /*
     功能：按任务类型编号查询对应的状态型任务规则枚举。
     */
    fun getTaskStateCenterByTaskType(taskType: Int): EnumTaskStateCenter? {
        return taskType2StateCenterMap[taskType]
    }

    /*
     功能：判断指定任务类型编号是否已在规则表中注册。
     */
    fun isRegisteredTaskType(taskType: Int): Boolean {
        return taskType2StateCenterMap.containsKey(taskType) || taskType2TimesCenterMap.containsKey(taskType)
    }

    /*
     功能：获取指定任务类型对应的进度更新规则。
     */
    fun getUpdateRule(taskType: Int): EnumTaskProgressUpdate {
        val stateCenter = taskType2StateCenterMap[taskType]
        if (stateCenter != null) {
            return stateCenter.updateRule
        }
        val timesCenter = checkNotNull(taskType2TimesCenterMap[taskType]) {
            "未注册的任务类型：$taskType"
        }
        return timesCenter.updateRule
    }

    /*
     功能：获取指定任务类型对应的完成比较运算符。
     */
    fun getOperator(taskType: Int): EnumOperator {
        val stateCenter = taskType2StateCenterMap[taskType]
        if (stateCenter != null) {
            return stateCenter.enumOperator
        }
        val timesCenter = checkNotNull(taskType2TimesCenterMap[taskType]) {
            "未注册的任务类型：$taskType"
        }
        return timesCenter.enumOperator
    }

    /*
     功能：校验非负约束并按任务类型的更新规则计算新进度值。
     */
    fun updateProgress(taskType: Int, oldProgress: Long, value: Long): Long {
        if (oldProgress < 0L || value < 0L) {
            throw IllegalArgumentException("任务进度不能为负：oldProgress=$oldProgress, value=$value")
        }
        return getUpdateRule(taskType).apply(oldProgress, value)
    }

    /*
     功能：按任务类型的比较运算符判定当前进度是否达成目标值。
     */
    fun isComplete(taskType: Int, progress: Long, targetNum: Long): Boolean {
        return getOperator(taskType).isFinish(progress, targetNum)
    }
}
