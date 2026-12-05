package game.common.constant

import game.common.time.GameClock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/*
 全局业务常量与日期计算。
 */
object GameConstants {
    // 账号跨服过期占位时间（毫秒）
    const val ACCOUNT_STALE_OCCUPANCY_MS: Long = 60_000L

    // 每日重置时区（Asia/Shanghai）
    val GAME_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

    // 日期键格式化器
    private val DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")

    /*
     功能：获取当前业务日期字符串（yyyyMMdd，按 Asia/Shanghai 0 点与分布式逻辑时钟计算）。
     */
    fun currentDayKey(nowMillis: Long = GameClock.nowMillis()): String {
        return Instant.ofEpochMilli(nowMillis).atZone(GAME_ZONE).format(DAY_FORMATTER)
    }
}
