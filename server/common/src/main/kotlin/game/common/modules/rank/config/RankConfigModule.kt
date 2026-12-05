package game.common.modules.rank.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.RankConfig
import game.common.xls.Tables

/*
 功能：排行榜配置模块，按 rankId 索引所有榜单的 Redis 键与查询条数规则。
 */
object RankConfigModule : IConfigModule {
    // 排行榜 ID 到配置记录的映射
    @Volatile
    var rankId2RankConfigMap: Map<Int, RankConfig> = emptyMap()
        private set

    // 全量排行榜配置列表
    @Volatile
    var allRankConfigs: List<RankConfig> = emptyList()
        private set

    // 默认查询排行榜配置
    @Volatile
    lateinit var defaultRankConfig: RankConfig
        private set

    override fun loadConfig(tables: Tables) {
        val rankConfigsTmp = tables.tbRankConfig.dataList.toList()
        require(rankConfigsTmp.isNotEmpty()) { "RankConfig 排行榜配置表不能为空" }

        val rankId2RankConfigMapTmp = linkedMapOf<Int, RankConfig>()
        val usedRedisKeys = hashSetOf<String>()
        for (rankConfig in rankConfigsTmp) {
            require(rankConfig.rankId > 0) { "排行榜 rankId 必须大于 0: ${rankConfig.rankId}" }
            require(rankConfig.redisKey.isNotBlank()) { "排行榜 redisKey 不能为空: rankId=${rankConfig.rankId}" }
            require(usedRedisKeys.add(rankConfig.redisKey)) { "排行榜 redisKey 重复: ${rankConfig.redisKey}" }
            require(rankConfig.defaultLimit > 0) { "排行榜默认条数必须大于 0: rankId=${rankConfig.rankId}" }
            require(rankConfig.maxLimit >= rankConfig.defaultLimit) {
                "排行榜最大条数不能小于默认条数: rankId=${rankConfig.rankId}"
            }
            val previousConfig = rankId2RankConfigMapTmp.put(rankConfig.rankId, rankConfig)
            require(previousConfig == null) { "排行榜 rankId 重复: ${rankConfig.rankId}" }
        }

        rankId2RankConfigMap = rankId2RankConfigMapTmp.toMap()
        allRankConfigs = rankConfigsTmp
        defaultRankConfig = rankConfigsTmp.first()
    }

    fun getRankConfig(rankId: Int): RankConfig? {
        return rankId2RankConfigMap[rankId]
    }

    fun requireRankConfig(rankId: Int): RankConfig {
        return requireNotNull(rankId2RankConfigMap[rankId]) { "未找到排行榜配置: rankId=$rankId" }
    }
}
