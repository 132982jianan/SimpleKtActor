package game.game.modules.rank

import game.common.db.DbPlayer
import game.common.modules.rank.RankRedisService
import game.common.modules.rank.config.RankConfigModule
import game.common.modules.rank.model.RankPlayerMeta
import game.common.mongo.Db
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.proto.ErrorCode
import game.proto.RankEntry
import game.proto.RankListReq
import game.proto.RankListResp
import game.proto.RankType

/*
 功能：排行榜领域入口服务，负责同步玩家多维榜单分数及查询各类排行榜数据。
 */
object RankService : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val rankRedisService: RankRedisService
        get() = SingletonFactory.getInst(RankRedisService::class.java)

    /*
     功能：查询指定类型的排行榜与玩家自己的排名，返回排行结果。
     */
    suspend fun handleRankList(playerActor: PlayerActor, rankListReq: RankListReq) {
        val playerActorState = playerActor.state
        val rankListResp = queryRankList(playerActorState.dbPlayer, rankListReq.rankType, rankListReq.topN)
        playerService.postToClient(playerActorState, rankListResp)
    }

    /*
     功能：按排行榜配置表同步玩家最新数据至 Redis 各榜单 ZSet 与元数据 Hash。
     */
    suspend fun syncPlayerRank(dbPlayer: DbPlayer) {
        // 1. 遍历所有排行榜配置，提取玩家对应维度数值并写入 Redis ZSet
        val nowMillis = rankRedisService.currentRankTimeMillis()
        for (rankConfig in RankConfigModule.allRankConfigs) {
            val rankValue = extractPlayerRankValue(rankConfig.rankId, dbPlayer) ?: continue
            val actualKey = resolveRedisKey(rankConfig.rankId, rankConfig.redisKey, dbPlayer.sectorId)
            rankRedisService.updateRankScore(actualKey, dbPlayer._id, rankValue, nowMillis)
        }
        // 2. 同步刷新排行榜展示所需的玩家昵称与战绩元数据 Hash
        rankRedisService.updateRankPlayerMeta(
            RankPlayerMeta(
                playerId = dbPlayer._id,
                nickname = dbPlayer.nickname,
                score = dbPlayer.score,
                beans = dbPlayer.beans,
                wins = dbPlayer.gomokuStats.wins,
                losses = dbPlayer.gomokuStats.losses,
                draws = dbPlayer.gomokuStats.draws,
            ),
        )
    }

    /*
     功能：查询指定维度的排行榜 TopN 及自身当前排名。
     */
    suspend fun queryRankList(
        dbPlayer: DbPlayer,
        rankType: RankType,
        topN: Int,
    ): RankListResp {
        // 1. 解析目标榜单配置与合法的 TopN 查询条数
        val rankConfig = RankConfigModule.getRankConfig(rankType.number) ?: RankConfigModule.defaultRankConfig
        val rankTypeToQuery = RankType.forNumber(rankConfig.rankId) ?: RankType.RankScore
        val entryLimit = if (topN <= 0) {
            rankConfig.defaultLimit
        } else {
            topN.coerceIn(1, rankConfig.maxLimit)
        }

        // 2. 拉取 Redis 榜单 TopN，并批量查询元数据与缺失玩家的数据库兜底信息
        val actualKey = resolveRedisKey(rankTypeToQuery.number, rankConfig.redisKey, dbPlayer.sectorId)
        val rankedEntries = rankRedisService.getTopRank(actualKey, entryLimit)
        val rankedPlayerIds = rankedEntries.map { it.playerId }
        val playerIdToRankPlayerMetaMap = rankRedisService.getRankMetas(rankedPlayerIds)

        val uncachedPlayerIds = rankedPlayerIds.filter { it !in playerIdToRankPlayerMetaMap.keys }
        val playerIdToUncachedDbPlayerMap = if (uncachedPlayerIds.isNotEmpty()) {
            Db.dbPlayer.findManyByIds(uncachedPlayerIds).associateBy { it._id }
        } else {
            emptyMap()
        }

        // 3. 计算玩家自身排名与分数并组装最终排行榜响应列表
        val displayedPosition = rankedPlayerIds.indexOf(dbPlayer._id)
        val myRank = if (displayedPosition >= 0) {
            displayedPosition + 1
        } else {
            rankRedisService.getPlayerRank(actualKey, dbPlayer._id)
        }
        val myScore = extractPlayerRankValue(rankTypeToQuery.number, dbPlayer) ?: 0L
        val rankListRespBuilder = RankListResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRankType(rankTypeToQuery)
            .setMyRank(myRank)
            .setMyScore(myScore)

        var rank = 1
        for (rankedEntry in rankedEntries) {
            val rankedPlayerId = rankedEntry.playerId
            val rankMeta = playerIdToRankPlayerMetaMap[rankedPlayerId]
            val storedPlayer = playerIdToUncachedDbPlayerMap[rankedPlayerId]
            val nickname = rankMeta?.nickname ?: storedPlayer?.nickname ?: rankedPlayerId.toString()
            val rankEntryBuilder = RankEntry.newBuilder()
                .setRank(rank)
                .setPlayerId(rankedPlayerId)
                .setNickname(nickname)
                .setScore(rankedEntry.value)
            rankListRespBuilder.addEntries(rankEntryBuilder)
            rank++
        }
        return rankListRespBuilder.build()
    }

    private fun resolveRedisKey(rankId: Int, baseKey: String, sectorId: Int): String {
        return when (rankId) {
            RankType.RankSlgPower.number,
            RankType.RankSlgKill.number,
            RankType.RankSlgGuildPower.number,
            -> "$baseKey:$sectorId"
            else -> baseKey
        }
    }

    private fun extractPlayerRankValue(rankId: Int, dbPlayer: DbPlayer): Long? {
        return when (rankId) {
            RankType.RankScore.number -> dbPlayer.score.toLong()
            RankType.RankBeans.number -> dbPlayer.beans
            RankType.RankSlgPower.number -> dbPlayer.slgData.totalPower
            RankType.RankSlgKill.number -> dbPlayer.slgData.totalKills
            else -> null
        }
    }
}
