package game.game.modules.activity.manager

import game.common.constant.GameConstants
import game.common.db.DbPlayer
import game.common.modules.activity.config.ActivityConfigModule
import game.common.mongo.GlobalDb
import game.common.service.IService
import game.common.xls.ActivityTimeControlConfig
import game.game.modules.activity.enums.EnumActivityTimeType
import java.time.Instant as JavaInstant
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * 活动时间策略管理器（参考 SLM ActivityUtil）：依据上海时区计算四种时间策略的开启/结束窗口及活动天数。
 */
object ActivityTimeManager : IService {
    /** 将毫秒时间戳对齐到上海时区当日零点。 */
    fun dayStartAt(millis: Long): Instant {
        val startMillis = JavaInstant.ofEpochMilli(millis)
            .atZone(GameConstants.GAME_ZONE)
            .toLocalDate()
            .atStartOfDay(GameConstants.GAME_ZONE)
            .toInstant()
            .toEpochMilli()
        return Instant.fromEpochMilliseconds(startMillis)
    }

    /** 将 Instant 对齐到上海时区当日零点。 */
    fun dayStartAt(instant: Instant): Instant {
        return dayStartAt(instant.toEpochMilliseconds())
    }

    /** 计算指定控制策略在当前时刻是否达到开启时间；未到开启时间或配置缺失返回 null。 */
    fun resolveOpenAt(
        controlConfig: ActivityTimeControlConfig,
        profile: DbPlayer,
        nowInstant: Instant,
        serverFirstOpenAt: Instant? = GlobalDb.firstOpenAt,
    ): Instant? {
        // 1. 解析当日零点与时间策略类型枚举
        val todayStart = dayStartAt(nowInstant)
        val timeTypeEnum = EnumActivityTimeType.fromTimeType(controlConfig.timeType) ?: return null
        // 2. 按不同时间策略（创角/定点/开服/常驻/每日时段）推算开启时间
        val openAt = when (timeTypeEnum) {
            EnumActivityTimeType.CREATE_ROLE -> {
                val createdDayStart = dayStartAt(profile.createdAt)
                val offsetDays = (controlConfig.openOffsetDays - 1).coerceAtLeast(0)
                createdDayStart + offsetDays.days
            }
            EnumActivityTimeType.FIXED_TIME -> {
                val fixedMillis = ActivityConfigModule.getFixedOpenMillis(controlConfig.controlId) ?: return null
                Instant.fromEpochMilliseconds(fixedMillis)
            }
            EnumActivityTimeType.SERVER_OPEN -> {
                val firstOpen = serverFirstOpenAt ?: return null
                val openDayStart = dayStartAt(firstOpen)
                val offsetDays = (controlConfig.openOffsetDays - 1).coerceAtLeast(0)
                openDayStart + offsetDays.days
            }
            EnumActivityTimeType.PERMANENT -> {
                todayStart
            }
            EnumActivityTimeType.DAILY_WINDOW -> {
                val startTime = ActivityConfigModule.getDailyWindowStartTime(controlConfig.controlId) ?: return null
                val todayDate = JavaInstant.ofEpochMilli(nowInstant.toEpochMilliseconds())
                    .atZone(GameConstants.GAME_ZONE)
                    .toLocalDate()
                // 先检查昨日开启但跨零点延伸到今日的窗口，再检查今日窗口。
                val yesterdayOpen = Instant.fromEpochMilliseconds(
                    todayDate.minusDays(1L).atTime(startTime).atZone(GameConstants.GAME_ZONE).toInstant().toEpochMilli(),
                )
                val yesterdayClose = resolveCloseAt(yesterdayOpen, controlConfig)
                if (yesterdayClose != null && nowInstant >= yesterdayOpen && nowInstant < yesterdayClose) {
                    return yesterdayOpen
                }
                Instant.fromEpochMilliseconds(
                    todayDate.atTime(startTime).atZone(GameConstants.GAME_ZONE).toInstant().toEpochMilli(),
                )
            }
        }
        // 3. 尚未到达开启时间时返回 null
        if (openAt > nowInstant) {
            return null
        }
        return openAt
    }

    /** 根据开启时间与持续分钟/天数计算结束时间；durationMinutes 优先，均 <= 0 返回 null 表示常驻。 */
    fun resolveCloseAt(openAt: Instant, controlConfig: ActivityTimeControlConfig): Instant? {
        if (controlConfig.durationMinutes > 0) {
            return openAt + controlConfig.durationMinutes.minutes
        }
        if (controlConfig.durationDays > 0) {
            return openAt + controlConfig.durationDays.days
        }
        return null
    }

    /** 根据开启时间与持续天数计算结束时间；durationDays <= 0 返回 null 表示常驻无结束时间。 */
    fun resolveCloseAt(openAt: Instant, durationDays: Int): Instant? {
        if (durationDays <= 0) {
            return null
        }
        return openAt + durationDays.days
    }

    /** 计算当前处于活动开启的第几天（开启当日为第 1 天）。 */
    fun getActivityDayIndex(openAt: Instant, nowMillis: Long): Int {
        val openDate = JavaInstant.ofEpochMilli(openAt.toEpochMilliseconds())
            .atZone(GameConstants.GAME_ZONE)
            .toLocalDate()
        val currentDate = JavaInstant.ofEpochMilli(nowMillis)
            .atZone(GameConstants.GAME_ZONE)
            .toLocalDate()
        val diffDays = ChronoUnit.DAYS.between(openDate, currentDate).toInt()
        return (diffDays + 1).coerceAtLeast(1)
    }
}
