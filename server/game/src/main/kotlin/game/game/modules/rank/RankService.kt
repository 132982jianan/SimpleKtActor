package game.game.modules.rank

import game.common.db.DbPlayer
import game.common.modules.rank.RankRedisService
import game.common.modules.rank.config.RankConfigModule
import game.common.modules.rank.model.RankPlayerMeta
import game.common.mongo.Db
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.proto.ErrorCode
import game.proto.RankEntry
import game.proto.RankListReq
import game.proto.RankListResp
import game.proto.RankType

object RankService : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val rankRedisService: RankRedisService
        get() = SingletonFactory.getInst(RankRedisService::class.java)

    /*
     功能：查询指定类型的排行榜与玩家自己的排名，返回排行结果。
     */
    suspend fun handleRankList(player: Player, request: RankListReq) {
        val rankListResponse = queryRankList(player.dbPlayer, request.rankType, request.topN)
        playerService.postToClient(player, rankListResponse)
    }

    /*
     功能：按排行榜配置表同步玩家最新数据至 Redis 各榜单 ZSet 与元数据 Hash。
     */
    suspend fun syncPlayerRank(player: DbPlayer) {
        val nowMillis = rankRedisService.currentRankTimeMillis()
        for (rankConfig in RankConfigModule.allRankConfigs) {
            val rankValue = extractPlayerRankValue(rankConfig.rankId, player) ?: continue
            val actualKey = resolveRedisKey(rankConfig.rankId, rankConfig.redisKey, player.sectorId)
            rankRedisService.updateRankScore(actualKey, player._id, rankValue, nowMillis)
        }
        rankRedisService.updateRankPlayerMeta(
            RankPlayerMeta(
                playerId = player._id,
                nickname = player.nickname,
                score = player.score,
                beans = player.beans,
                wins = player.gomokuStats.wins,
                losses = player.gomokuStats.losses,
                draws = player.gomokuStats.draws,
            ),
        )
    }

    /*
     功能：查询指定维度的排行榜 TopN 及自身当前排名。
     */
    suspend fun queryRankList(
        player: DbPlayer,
        rankType: RankType,
        topN: Int,
    ): RankListResp {
        val rankConfig = RankConfigModule.getRankConfig(rankType.number) ?: RankConfigModule.defaultRankConfig
        val rankTypeToQuery = RankType.forNumber(rankConfig.rankId) ?: RankType.RankScore
        val entryLimit = if (topN <= 0) {
            rankConfig.defaultLimit
        } else {
            topN.coerceIn(1, rankConfig.maxLimit)
        }

        val actualKey = resolveRedisKey(rankTypeToQuery.number, rankConfig.redisKey, player.sectorId)
        val rankedEntries = rankRedisService.getTopRank(actualKey, entryLimit)
        val rankedPlayerIds = rankedEntries.map { it.playerId }
        val playerId2RankPlayerMetaMap = rankRedisService.getRankMetas(rankedPlayerIds)

        val uncachedPlayerIds = rankedPlayerIds.filter { it !in playerId2RankPlayerMetaMap.keys }
        val playerId2UncachedDbPlayerMap = if (uncachedPlayerIds.isNotEmpty()) {
            Db.dbPlayer.findManyByIds(uncachedPlayerIds).associateBy { it._id }
        } else {
            emptyMap()
        }

        val displayedPosition = rankedPlayerIds.indexOf(player._id)
        val myRank = if (displayedPosition >= 0) {
            displayedPosition + 1
        } else {
            rankRedisService.getPlayerRank(actualKey, player._id)
        }
        val myScore = extractPlayerRankValue(rankTypeToQuery.number, player) ?: 0L
        val rankListResponse = RankListResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRankType(rankTypeToQuery)
            .setMyRank(myRank)
            .setMyScore(myScore)

        var rank = 1
        for (rankedEntry in rankedEntries) {
            val rankedPlayerId = rankedEntry.playerId
            val rankMeta = playerId2RankPlayerMetaMap[rankedPlayerId]
            val storedPlayer = playerId2UncachedDbPlayerMap[rankedPlayerId]
            val nickname = rankMeta?.nickname ?: storedPlayer?.nickname ?: rankedPlayerId.toString()
            val entry = RankEntry.newBuilder()
                .setRank(rank)
                .setPlayerId(rankedPlayerId)
                .setNickname(nickname)
                .setScore(rankedEntry.value)
            rankListResponse.addEntries(entry)
            rank++
        }
        return rankListResponse.build()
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

    private fun extractPlayerRankValue(rankId: Int, player: DbPlayer): Long? {
        return when (rankId) {
            RankType.RankScore.number -> player.score.toLong()
            RankType.RankBeans.number -> player.beans
            RankType.RankSlgPower.number -> player.slgData.totalPower
            RankType.RankSlgKill.number -> player.slgData.totalKills
            else -> null
        }
    }
}
