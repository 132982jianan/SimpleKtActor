package game.common.modules.activity.config

import game.common.constant.GameConstants
import game.common.modules.config.model.IConfigModule
import game.common.xls.ActivityDataConfig
import game.common.xls.ActivitySignConfig
import game.common.xls.ActivitySignMilestoneConfig
import game.common.xls.ActivityTabConfig
import game.common.xls.ActivityTimeControlConfig
import game.common.xls.ActivityTimeGiftConfig
import game.common.xls.EActivityGenre
import game.common.xls.EActivityTimeType
import game.common.xls.Tables
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * 活动系统配置模块：统一索引时间控制、活动页签、活动实例及各模板子表，启动与热重载共用同一套校验逻辑。
 */
object ActivityConfigModule : IConfigModule {
    private val fixedTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val dailyTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    private val validTimeTypeSet = setOf(
        EActivityTimeType.create_role,
        EActivityTimeType.fixed_time,
        EActivityTimeType.server_open,
        EActivityTimeType.permanent,
        EActivityTimeType.daily_window,
    )

    private val validGenreSet = setOf(
        EActivityGenre.sign,
        EActivityGenre.time_gift,
    )

    @Volatile
    var controlId2ControlConfigMap: Map<Int, ActivityTimeControlConfig> = emptyMap()
        private set

    @Volatile
    var controlId2FixedOpenMillisMap: Map<Int, Long> = emptyMap()
        private set

    @Volatile
    var controlId2DailyWindowStartTimeMap: Map<Int, LocalTime> = emptyMap()
        private set

    @Volatile
    var tabId2TabConfigMap: Map<Int, ActivityTabConfig> = emptyMap()
        private set

    @Volatile
    var orderedTabConfigList: List<ActivityTabConfig> = emptyList()
        private set

    @Volatile
    var activityId2DataConfigMap: Map<Int, ActivityDataConfig> = emptyMap()
        private set

    @Volatile
    var enabledActivityConfigList: List<ActivityDataConfig> = emptyList()
        private set

    @Volatile
    var groupId2SignDayListMap: Map<Int, List<ActivitySignConfig>> = emptyMap()
        private set

    @Volatile
    var groupId2SignDayMap: Map<Int, Map<Int, ActivitySignConfig>> = emptyMap()
        private set

    @Volatile
    var groupId2SignMilestoneListMap: Map<Int, List<ActivitySignMilestoneConfig>> = emptyMap()
        private set

    @Volatile
    var groupId2SignMilestoneMap: Map<Int, Map<Int, ActivitySignMilestoneConfig>> = emptyMap()
        private set

    @Volatile
    var groupId2TimeGiftConfigMap: Map<Int, ActivityTimeGiftConfig> = emptyMap()
        private set

    override fun loadConfig(tables: Tables) {
        val controlList = tables.tbActivityTimeControlConfig.dataList
        val tabList = tables.tbActivityTabConfig.dataList
        val activityList = tables.tbActivityDataConfig.dataList
        val signDayList = tables.tbActivitySignConfig.dataList
        val signMilestoneList = tables.tbActivitySignMilestoneConfig.dataList
        val timeGiftList = tables.tbActivityTimeGiftConfig.dataList

        require(controlList.map { it.controlId }.distinct().size == controlList.size) {
            "活动时间控制表存在重复 controlId"
        }
        require(tabList.map { it.tabId }.distinct().size == tabList.size) {
            "活动页签表存在重复 tabId"
        }
        require(activityList.map { it.activityId }.distinct().size == activityList.size) {
            "活动实例表存在重复 activityId"
        }
        require(signDayList.map { it.id }.distinct().size == signDayList.size) {
            "签到每日奖励表存在重复 id"
        }
        require(signMilestoneList.map { it.id }.distinct().size == signMilestoneList.size) {
            "签到累签奖励表存在重复 id"
        }
        require(timeGiftList.map { it.groupId }.distinct().size == timeGiftList.size) {
            "定时吉时福利表存在重复 groupId"
        }

        val controlMapTmp = LinkedHashMap<Int, ActivityTimeControlConfig>(controlList.size)
        val fixedOpenMillisMapTmp = LinkedHashMap<Int, Long>()
        val dailyWindowStartTimeMapTmp = LinkedHashMap<Int, LocalTime>()
        for (control in controlList) {
            require(
                control.controlId > 0 &&
                    control.timeType in validTimeTypeSet &&
                    control.mutualGroup >= 0 &&
                    control.durationDays >= 0 &&
                    control.durationMinutes >= 0,
            ) {
                "活动时间控制配置无效：controlId=${control.controlId}"
            }
            if (control.timeType == EActivityTimeType.fixed_time) {
                require(control.openTime.isNotBlank()) {
                    "固定时间活动缺少 openTime：controlId=${control.controlId}"
                }
                val parsedMillis = LocalDateTime.parse(control.openTime.trim(), fixedTimeFormatter)
                    .atZone(GameConstants.GAME_ZONE)
                    .toInstant()
                    .toEpochMilli()
                fixedOpenMillisMapTmp[control.controlId] = parsedMillis
            }
            if (control.timeType == EActivityTimeType.daily_window) {
                require(control.openTime.isNotBlank() && control.durationMinutes > 0 && control.durationMinutes < 1440) {
                    "每日固定时段活动配置无效（需 HH:mm:ss 且 0 < durationMinutes < 1440）：controlId=${control.controlId}"
                }
                dailyWindowStartTimeMapTmp[control.controlId] = LocalTime.parse(control.openTime.trim(), dailyTimeFormatter)
            }
            if (control.timeType == EActivityTimeType.create_role || control.timeType == EActivityTimeType.server_open) {
                require(control.openOffsetDays >= 1) {
                    "创角/开服偏移天数必须 >= 1：controlId=${control.controlId}"
                }
            }
            controlMapTmp[control.controlId] = control
        }

        val tabMapTmp = LinkedHashMap<Int, ActivityTabConfig>(tabList.size)
        for (tab in tabList) {
            require(tab.tabId > 0 && tab.name.isNotBlank()) {
                "活动页签配置无效：tabId=${tab.tabId}"
            }
            tabMapTmp[tab.tabId] = tab
        }

        val signDayGroupListTmp = LinkedHashMap<Int, MutableList<ActivitySignConfig>>()
        val signDayGroupMapTmp = LinkedHashMap<Int, MutableMap<Int, ActivitySignConfig>>()
        for (signRow in signDayList) {
            require(signRow.id > 0 && signRow.groupId > 0 && signRow.day > 0 && signRow.rewardBeans > 0) {
                "签到每日奖励配置无效：id=${signRow.id}"
            }
            val dayMap = signDayGroupMapTmp.computeIfAbsent(signRow.groupId) { LinkedHashMap() }
            require(dayMap.putIfAbsent(signRow.day, signRow) == null) {
                "同一签到组存在重复天数：groupId=${signRow.groupId}, day=${signRow.day}"
            }
            signDayGroupListTmp.computeIfAbsent(signRow.groupId) { ArrayList() }.add(signRow)
        }

        val signMilestoneGroupListTmp = LinkedHashMap<Int, MutableList<ActivitySignMilestoneConfig>>()
        val signMilestoneGroupMapTmp = LinkedHashMap<Int, MutableMap<Int, ActivitySignMilestoneConfig>>()
        for (milestoneRow in signMilestoneList) {
            require(
                milestoneRow.id > 0 &&
                    milestoneRow.groupId > 0 &&
                    milestoneRow.needDays > 0 &&
                    milestoneRow.rewardBeans > 0,
            ) {
                "签到累签奖励配置无效：id=${milestoneRow.id}"
            }
            val milestoneMap = signMilestoneGroupMapTmp.computeIfAbsent(milestoneRow.groupId) { LinkedHashMap() }
            milestoneMap[milestoneRow.id] = milestoneRow
            signMilestoneGroupListTmp.computeIfAbsent(milestoneRow.groupId) { ArrayList() }.add(milestoneRow)
        }
        for ((groupId, milestoneRows) in signMilestoneGroupListTmp) {
            val totalDays = signDayGroupListTmp[groupId]?.size ?: 0
            require(
                milestoneRows.distinctBy { it.needDays }.size == milestoneRows.size &&
                    milestoneRows.all { it.needDays <= totalDays },
            ) {
                "累签档位重复或超出总签到天数：groupId=$groupId"
            }
        }

        val timeGiftMapTmp = LinkedHashMap<Int, ActivityTimeGiftConfig>(timeGiftList.size)
        for (giftRow in timeGiftList) {
            require(giftRow.groupId > 0 && giftRow.title.isNotBlank() && giftRow.rewardBeans > 0) {
                "定时吉时福利配置无效：groupId=${giftRow.groupId}"
            }
            timeGiftMapTmp[giftRow.groupId] = giftRow
        }

        val activityMapTmp = LinkedHashMap<Int, ActivityDataConfig>(activityList.size)
        for (activity in activityList) {
            require(
                activity.activityId > 0 &&
                    activity.name.isNotBlank() &&
                    activity.genreId in validGenreSet &&
                    controlMapTmp.containsKey(activity.timeControlId) &&
                    tabMapTmp.containsKey(activity.tabId) &&
                    activity.groupId > 0,
            ) {
                "活动实例配置无效：activityId=${activity.activityId}"
            }
            if (activity.genreId == EActivityGenre.sign) {
                require(!signDayGroupListTmp[activity.groupId].isNullOrEmpty()) {
                    "签到活动缺少每日奖励配置：activityId=${activity.activityId}, groupId=${activity.groupId}"
                }
            }
            if (activity.genreId == EActivityGenre.time_gift) {
                require(timeGiftMapTmp.containsKey(activity.groupId)) {
                    "定时福利活动缺少福利配置：activityId=${activity.activityId}, groupId=${activity.groupId}"
                }
            }
            activityMapTmp[activity.activityId] = activity
        }

        controlId2ControlConfigMap = controlMapTmp.toMap()
        controlId2FixedOpenMillisMap = fixedOpenMillisMapTmp.toMap()
        controlId2DailyWindowStartTimeMap = dailyWindowStartTimeMapTmp.toMap()
        tabId2TabConfigMap = tabMapTmp.toMap()
        orderedTabConfigList = tabList.sortedWith(compareBy({ it.sortOrder }, { it.tabId }))
        activityId2DataConfigMap = activityMapTmp.toMap()
        enabledActivityConfigList = activityList
            .filter { it.enabled }
            .sortedWith(compareBy({ it.sortOrder }, { it.activityId }))
        groupId2SignDayListMap = signDayGroupListTmp.mapValues { (_, list) -> list.sortedBy { it.day } }
        groupId2SignDayMap = signDayGroupMapTmp.mapValues { (_, map) -> map.toMap() }
        groupId2SignMilestoneListMap = signMilestoneGroupListTmp.mapValues { (_, list) ->
            list.sortedWith(compareBy({ it.needDays }, { it.id }))
        }
        groupId2SignMilestoneMap = signMilestoneGroupMapTmp.mapValues { (_, map) -> map.toMap() }
        groupId2TimeGiftConfigMap = timeGiftMapTmp.toMap()
    }

    fun getControlConfig(controlId: Int): ActivityTimeControlConfig? {
        return controlId2ControlConfigMap[controlId]
    }

    fun getFixedOpenMillis(controlId: Int): Long? {
        return controlId2FixedOpenMillisMap[controlId]
    }

    fun getDailyWindowStartTime(controlId: Int): LocalTime? {
        return controlId2DailyWindowStartTimeMap[controlId]
    }

    fun getTimeGiftConfig(groupId: Int): ActivityTimeGiftConfig? {
        return groupId2TimeGiftConfigMap[groupId]
    }

    fun getActivityConfig(activityId: Int): ActivityDataConfig? {
        return activityId2DataConfigMap[activityId]
    }

    fun getSignDayList(groupId: Int): List<ActivitySignConfig> {
        return groupId2SignDayListMap[groupId] ?: emptyList()
    }

    fun getSignDayConfig(groupId: Int, day: Int): ActivitySignConfig? {
        return groupId2SignDayMap[groupId]?.get(day)
    }

    fun getSignMilestoneList(groupId: Int): List<ActivitySignMilestoneConfig> {
        return groupId2SignMilestoneListMap[groupId] ?: emptyList()
    }

    fun getSignMilestoneConfig(groupId: Int, milestoneId: Int): ActivitySignMilestoneConfig? {
        return groupId2SignMilestoneMap[groupId]?.get(milestoneId)
    }
}
