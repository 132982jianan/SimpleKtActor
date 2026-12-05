package game.game.modules.task.enums

import game.common.constant.GameConstants
import game.common.xls.ETaskRefreshType
import game.game.modules.task.model.TaskCycle
import java.time.DayOfWeek
import java.time.Instant
import java.time.temporal.TemporalAdjusters
import kotlinx.datetime.toKotlinLocalDate

/** 任务刷新类型规则枚举，直接依据配置表 int32 刷新类型计算当前周期起止。 */
enum class EnumTaskRefreshType(
    val refreshType: Int,
    val periodResetFlag: Boolean,
) {
    // 不刷新：永久保留，不按周期重置。
    NONE(ETaskRefreshType.none, false) {
        override fun cycleAt(nowMillis: Long): TaskCycle {
            return TaskCycle(
                refreshType = refreshType,
                periodStart = null,
                expiresAt = 0L,
            )
        }
    },

    // 每日刷新：按上海时区零点切换。
    DAILY(ETaskRefreshType.daily, true) {
        override fun cycleAt(nowMillis: Long): TaskCycle {
            val day = Instant.ofEpochMilli(nowMillis).atZone(GameConstants.GAME_ZONE).toLocalDate()
            val expiresAt = day.plusDays(1L).atStartOfDay(GameConstants.GAME_ZONE).toInstant().toEpochMilli()
            return TaskCycle(
                refreshType = refreshType,
                periodStart = day.toKotlinLocalDate(),
                expiresAt = expiresAt,
            )
        }
    },

    // 每周刷新：按上海时区每周一零点切换。
    WEEKLY(ETaskRefreshType.weekly, true) {
        override fun cycleAt(nowMillis: Long): TaskCycle {
            val day = Instant.ofEpochMilli(nowMillis).atZone(GameConstants.GAME_ZONE).toLocalDate()
            val weekStart = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val expiresAt = weekStart.plusDays(7L).atStartOfDay(GameConstants.GAME_ZONE).toInstant().toEpochMilli()
            return TaskCycle(
                refreshType = refreshType,
                periodStart = weekStart.toKotlinLocalDate(),
                expiresAt = expiresAt,
            )
        }
    };

    abstract fun cycleAt(nowMillis: Long): TaskCycle

    companion object {
        private val refreshType2EnumMap: Map<Int, EnumTaskRefreshType> = entries.associateBy { it.refreshType }

        fun fromRefreshType(refreshType: Int): EnumTaskRefreshType? {
            return refreshType2EnumMap[refreshType]
        }

        fun requireFromRefreshType(refreshType: Int): EnumTaskRefreshType {
            return checkNotNull(refreshType2EnumMap[refreshType]) {
                "未知任务刷新类型：$refreshType"
            }
        }
    }
}
