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

    /*
     功能：获取用于排行榜同分排序的当前时间戳（毫秒）。
     */
    suspend fun currentRankTimeMillis(): Long {
        return rankRedisManager.currentRankTimeMillis()
    }

    /*
     功能：更新指定玩家在目标排行榜 ZSet 中的分值。
     */
    suspend fun updateRankScore(
        rankKey: String,
        playerId: Long,
        value: Long,
        epochMillis: Long? = null,
    ) {
        rankRedisManager.updateRankScore(rankKey, playerId, value, epochMillis)
    }

    /*
     功能：更新玩家排行榜展示元数据至 Redis Hash。
     */
    suspend fun updateRankPlayerMeta(
        meta: RankPlayerMeta,
        metaHashKey: String = RedisKeyEnum.RANK_PLAYER_META_HASH.key,
    ) {
        rankRedisManager.updateRankPlayerMeta(meta, metaHashKey)
    }

    /*
     功能：查询目标排行榜前 N 名玩家榜单条目。
     */
    suspend fun getTopRank(rankKey: String, limit: Int): List<RankStanding> {
        return rankRedisManager.getTopRank(rankKey, limit)
    }

    /*
     功能：查询指定玩家在目标排行榜中的当前名次。
     */
    suspend fun getPlayerRank(rankKey: String, playerId: Long): Int {
        return rankRedisManager.getPlayerRank(rankKey, playerId)
    }

    /*
     功能：将指定玩家从目标排行榜中移除。
     */
    suspend fun removePlayerFromRank(rankKey: String, playerId: Long) {
        rankRedisManager.removePlayerFromRank(rankKey, playerId)
    }

    /*
     功能：批量查询多名玩家的排行榜展示元数据。
     */
    suspend fun getRankMetas(playerIds: List<Long>): Map<Long, RankPlayerMeta> {
        return rankRedisManager.getRankMetas(playerIds)
    }
}
