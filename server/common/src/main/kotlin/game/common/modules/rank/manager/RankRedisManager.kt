package game.common.modules.rank.manager

import game.common.modules.rank.model.RankPlayerMeta
import game.common.modules.rank.model.RankStanding
import game.common.redis.RedisKeyEnum
import game.common.redis.RedisManager
import game.common.service.IService
import game.common.service.SingletonFactory
import java.time.Instant
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.Json

/*
 功能：排行榜 Redis 存储管理器，负责各榜单 ZSet 排名读写与玩家展示元数据 Hash 维护。
 */
object RankRedisManager : IService {
    private val rankTimeUpperBoundMillis: Long = Instant.parse("2100-01-01T00:00:00Z").toEpochMilli()

    private val rankMetaJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val redisManager: RedisManager
        get() = SingletonFactory.getInst(RedisManager::class.java)

    /**
     * 编码榜单 ZSet 分数：整数部分为业务分值，小数部分按时间倒序（早达成者小数更大）。
     */
    fun encodeRankScore(value: Long, epochMillis: Long): Double {
        val clampedEpochMillis = epochMillis.coerceAtLeast(1L)
        val remainingMillis = (rankTimeUpperBoundMillis - clampedEpochMillis).coerceAtLeast(1L)
        val timeFraction = remainingMillis / rankTimeUpperBoundMillis.toDouble()
        return value.toDouble() + timeFraction
    }

    /**
     * 获取排行榜排序使用的当前 Redis 服务端毫秒时间戳。
     */
    suspend fun currentRankTimeMillis(): Long {
        return redisManager.currentRedisTimeMillis()
    }

    /**
     * 更新指定榜单 ZSet；若玩家当前整数分值未变化则保留原达成顺序。
     */
    suspend fun updateRankScore(
        rankKey: String,
        playerId: Long,
        value: Long,
        epochMillis: Long? = null,
    ) {
        // 1. 读取当前 ZSet 分值，若整数部分未变化则保留原有达成顺序
        val redisCoroutinesCommands = redisManager.redisCoroutinesCommands
        val playerIdText = playerId.toString()
        val currentScore = redisCoroutinesCommands.zscore(rankKey, playerIdText)
        if (currentScore != null && currentScore.toLong() == value) {
            return
        }
        // 2. 确定达成时间戳并写入编码后的复合排行榜分数
        val actualEpochMillis = epochMillis ?: redisManager.currentRedisTimeMillis()
        redisCoroutinesCommands.zadd(rankKey, encodeRankScore(value, actualEpochMillis), playerIdText)
    }

    /**
     * 写入或刷新玩家的排行榜展示元数据 Hash。
     */
    suspend fun updateRankPlayerMeta(
        meta: RankPlayerMeta,
        metaHashKey: String = RedisKeyEnum.RANK_PLAYER_META_HASH.key,
    ) {
        redisManager.redisCoroutinesCommands.hset(
            metaHashKey,
            meta.playerId.toString(),
            rankMetaJson.encodeToString(meta),
        )
    }

    /**
     * 获取指定榜单前 N 名（按对应数值降序，同值按先达成优先）。
     */
    suspend fun getTopRank(rankKey: String, limit: Int): List<RankStanding> {
        val safeLimit = limit.coerceAtLeast(1)
        return redisManager.redisCoroutinesCommands.zrevrangeWithScores(rankKey, 0L, (safeLimit - 1).toLong())
            .toList()
            .map { scoredValue ->
                RankStanding(scoredValue.value.toLong(), scoredValue.score.toLong())
            }
    }

    /**
     * 查询玩家在指定榜单中的名次（从 1 开始；未上榜返回 0）。
     */
    suspend fun getPlayerRank(rankKey: String, playerId: Long): Int {
        val rankIndex = redisManager.redisCoroutinesCommands.zrevrank(rankKey, playerId.toString()) ?: return 0
        return rankIndex.toInt() + 1
    }

    /**
     * 从指定榜单 ZSet 中移除玩家条目（用于永久迁服时摘除原服 SLG 排行榜）。
     */
    suspend fun removePlayerFromRank(rankKey: String, playerId: Long) {
        redisManager.redisCoroutinesCommands.zrem(rankKey, playerId.toString())
    }

    /**
     * 批量读取排行榜玩家展示快照。
     */
    suspend fun getRankMetas(playerIds: List<Long>): Map<Long, RankPlayerMeta> {
        // 1. 空列表直接返回空映射，避免无意义 Redis 查询
        if (playerIds.isEmpty()) {
            return emptyMap()
        }
        // 2. 通过 HMGET 批量拉取目标玩家的排行榜元数据 JSON
        val hashKeyValues = redisManager.redisCoroutinesCommands.hmget(
            RedisKeyEnum.RANK_PLAYER_META_HASH.key,
            *playerIds.map { it.toString() }.toTypedArray(),
        ).toList()
        // 3. 反序列化有效条目并忽略损坏快照，返回玩家元数据映射
        val playerId2RankPlayerMetaMap = linkedMapOf<Long, RankPlayerMeta>()
        for (hashEntry in hashKeyValues) {
            if (hashEntry.hasValue()) {
                try {
                    playerId2RankPlayerMetaMap[hashEntry.key.toLong()] =
                        rankMetaJson.decodeFromString<RankPlayerMeta>(hashEntry.value)
                } catch (_: Exception) {
                    // 忽略损坏快照条目
                }
            }
        }
        return playerId2RankPlayerMetaMap
    }
}
