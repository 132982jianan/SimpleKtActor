package game.common.time

import game.common.constant.GameConstants
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.datetime.toKotlinLocalDate

/**
 * 分布式逻辑时钟（参考 SLM framework.time.GameClock）：
 * 全服业务统一使用 GameClock.nowMillis() 与 GameClock.currentDayKey()，
 * 支持通过 insight 管理端动态调整集群逻辑时间偏移量并测试跨天重置（每日领豆/好友送礼上限）。
 */
object GameClock {
    // [BUGFIX] 修复原 @Volatile var 非原子 check-then-act 在并发调时下可能出现小偏移覆盖大偏移的问题，改用 AtomicLong + CAS。
    private val gmAdjustMillis = AtomicLong(0L)

    fun systemNowMillis(): Long {
        return System.currentTimeMillis()
    }

    fun now(): kotlin.time.Instant = kotlin.time.Instant.fromEpochMilliseconds(nowMillis())

    fun today(): kotlinx.datetime.LocalDate = nowZoned().toLocalDate().toKotlinLocalDate()

    fun nowMillis(): Long {
        return System.currentTimeMillis() + gmAdjustMillis.get()
    }

    fun nowSeconds(): Long {
        return nowMillis() / 1000L
    }

    fun nowZoned(): ZonedDateTime {
        return Instant.ofEpochMilli(nowMillis()).atZone(GameConstants.GAME_ZONE)
    }

    fun currentDayKey(): String {
        return GameConstants.currentDayKey(nowMillis())
    }

    fun gmTimeOffsetMillis(): Long {
        return gmAdjustMillis.get()
    }

    /**
     * 更新逻辑时间偏移（默认仅允许向前推进；forceReset = true 时允许回退至 0）。
     */
    fun gmUpdateServerTimeOffset(offsetMillis: Long, forceReset: Boolean = false): Boolean {
        val safeOffset = offsetMillis.coerceAtLeast(0L)
        if (forceReset) {
            gmAdjustMillis.set(safeOffset)
            return true
        }
        while (true) {
            val current = gmAdjustMillis.get()
            if (safeOffset < current) {
                return false
            }
            if (gmAdjustMillis.compareAndSet(current, safeOffset)) {
                return true
            }
        }
    }

    /**
     * 计算次日 00:00:00 的逻辑时间戳（Asia/Shanghai）。
     */
    fun nextDayStartMillis(): Long {
        val current = nowZoned()
        val nextDay = current.toLocalDate().plusDays(1).atStartOfDay(GameConstants.GAME_ZONE)
        return nextDay.toInstant().toEpochMilli()
    }

    /**
     * 计算下周一 00:00:00 的逻辑时间戳（Asia/Shanghai）。
     */
    fun nextWeekStartMillis(): Long {
        val current = nowZoned()
        val nextMonday = current.toLocalDate()
            .with(TemporalAdjusters.next(DayOfWeek.MONDAY))
            .atStartOfDay(GameConstants.GAME_ZONE)
        return nextMonday.toInstant().toEpochMilli()
    }

    /**
     * 感知虚拟时间跳变的挂起等待（每次最多休眠 1 分钟，确保时间前跳后及时唤醒）。
     */
    suspend fun delayUntil(targetMillis: Long) {
        while (true) {
            val remain = targetMillis - nowMillis()
            if (remain <= 0L) {
                return
            }
            delay(minOf(remain, 60_000L))
        }
    }
}
