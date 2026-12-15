package game.common.modules.rank

import game.common.modules.rank.manager.RankRedisManager
import game.common.modules.rank.model.RankPlayerMeta
import game.common.modules.rank.model.RankStanding
import game.common.redis.RedisKeyEnum
import game.common.service.IService
import game.common.service.SingletonFactory

/*
 功能：公共排行榜 Redis 数据读写领域唯一入口。
 */
object RankRedisService : IService {
    private val rankRedisManager: RankRedisManager
        get() = SingletonFactory.getInst(RankRedisManager::class.java)

    suspend fun currentRankTimeMillis(): Long {
        return rankRedisManager.currentRankTimeMillis()
    }

    suspend fun updateRankScore(
        rankKey: String,
        playerId: Long,
        value: Long,
        epochMillis: Long? = null,
    ) {
        rankRedisManager.updateRankScore(rankKey, playerId, value, epochMillis)
    }

    suspend fun updateRankPlayerMeta(
        meta: RankPlayerMeta,
        metaHashKey: String = RedisKeyEnum.RANK_PLAYER_META_HASH.key,
    ) {
        rankRedisManager.updateRankPlayerMeta(meta, metaHashKey)
    }

    suspend fun getTopRank(rankKey: String, limit: Int): List<RankStanding> {
        return rankRedisManager.getTopRank(rankKey, limit)
    }

    suspend fun getPlayerRank(rankKey: String, playerId: Long): Int {
        return rankRedisManager.getPlayerRank(rankKey, playerId)
    }

    suspend fun removePlayerFromRank(rankKey: String, playerId: Long) {
        rankRedisManager.removePlayerFromRank(rankKey, playerId)
    }

    suspend fun getRankMetas(playerIds: List<Long>): Map<Long, RankPlayerMeta> {
        return rankRedisManager.getRankMetas(playerIds)
    }
}
