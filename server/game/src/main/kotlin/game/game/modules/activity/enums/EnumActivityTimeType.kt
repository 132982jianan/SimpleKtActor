package game.game.modules.activity.enums

import game.common.xls.EActivityTimeType

/** 活动时间控制策略枚举，映射配置表 int32 枚举 EActivityTimeType。 */
enum class EnumActivityTimeType(val timeType: Int) {
    // 按玩家创角日期偏移开启
    CREATE_ROLE(EActivityTimeType.create_role),

    // 按配置表固定开始时间开启
    FIXED_TIME(EActivityTimeType.fixed_time),

    // 按服务器首次开服日期偏移开启
    SERVER_OPEN(EActivityTimeType.server_open),

    // 常驻开启
    PERMANENT(EActivityTimeType.permanent),

    // 每日固定时段开启
    DAILY_WINDOW(EActivityTimeType.daily_window);

    companion object {
        private val timeType2EnumMap: Map<Int, EnumActivityTimeType> = entries.associateBy { it.timeType }

        fun fromTimeType(timeType: Int): EnumActivityTimeType? {
            return timeType2EnumMap[timeType]
        }
    }
}
