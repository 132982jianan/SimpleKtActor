package game.common.db

import kotlinx.datetime.LocalDate
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import game.common.mongo.DbDocument
import game.common.time.GameClock
import kotlinx.serialization.Serializable

/**
 * 玩家好友关系与每日送礼记录持久化文档（集合名：Friend）。
 */
@Serializable
data class DbFriend(
    override val _id: Long,
    val friends: Map<Long, @Contextual Instant> = emptyMap(),
    val receivedApplies: Map<Long, @Contextual Instant> = emptyMap(),
    val sentApplies: Map<Long, @Contextual Instant> = emptyMap(),
    @Contextual val dailyResetDay: LocalDate = GameClock.today(),
    val sentTodayTargets: Set<Long> = emptySet(),
    val sentTodayCount: Int = 0,
    val claimedTodayCount: Int = 0,
    val pendingGiftsFrom: List<Long> = emptyList(),
) : DbDocument<Long> {

    /**
     * 按 Asia/Shanghai 0 点与分布式逻辑时钟自动重置当日送礼/领礼计数（未领取的待领礼物保留）。
     */
    fun normalizeDaily(today: LocalDate = GameClock.today()): DbFriend {
        if (dailyResetDay == today) {
            return this
        }
        return copy(
            dailyResetDay = today,
            sentTodayTargets = emptySet(),
            sentTodayCount = 0,
            claimedTodayCount = 0,
        )
    }
}
