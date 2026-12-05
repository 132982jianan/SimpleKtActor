package game.common.modules.rank.model

import kotlinx.serialization.Serializable

/**
 * 排行榜中缓存的玩家展示快照（存于 Redis Hash，供积分榜与豆子榜共用）。
 */
@Serializable
data class RankPlayerMeta(
    val playerId: Long,
    val nickname: String,
    val score: Int,
    val beans: Long = 0L,
    val wins: Int,
    val losses: Int,
    val draws: Int,
)
