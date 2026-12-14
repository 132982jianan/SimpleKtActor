package game.common.modules.ball.config

import game.common.modules.ball.model.BallRankRewardRule
import game.common.modules.config.model.IConfigModule
import game.common.xls.BallTierConfig
import game.common.xls.Tables

/*
 功能：球球大作战全套配置模块（多场次经济/地图/奖励梯度与全局物理参数），启动与热重载共用同一套加载校验。
 */
object BallConfigModule : IConfigModule {
    const val BOOST_VOUCHER_ITEM_ID = 30001

    // 场次 ID -> 场次配置
    @Volatile
    var tierId2TierConfigMap: Map<Int, BallTierConfig> = emptyMap()
        private set

    // 按展示顺序排列的已启用场次列表
    @Volatile
    var enabledTierList: List<BallTierConfig> = emptyList()
        private set

    // 场次 ID -> 已解析校验的名次区间奖励列表
    @Volatile
    var tierId2RankRewardRuleListMap: Map<Int, List<BallRankRewardRule>> = emptyMap()
        private set

    // 玩家初始单球质量
    @Volatile
    var baseMass: Int = 20
        private set

    // 基础移动速度（unit/s）
    @Volatile
    var baseSpeed: Int = 340
        private set

    // 最低移动速度（unit/s）
    @Volatile
    var minSpeed: Int = 115
        private set

    // 单玩家最大分身球数量
    @Volatile
    var maxCells: Int = 16
        private set

    // 全灭安全区复活倒计时（秒）
    @Volatile
    var respawnSec: Int = 3
        private set

    // 新手免费场每日最多领奖次数
    @Volatile
    var freeDailyRewardLimit: Int = 5
        private set

    override fun loadConfig(tables: Tables) {
        val tierConfigList = tables.tbBallTierConfig.dataList
        require(tierConfigList.isNotEmpty()) { "球球大作战场次配置表不能为空" }
        require(tierConfigList.map { it.tierId }.distinct().size == tierConfigList.size) {
            "球球大作战场次配置存在重复 tierId"
        }

        val tierId2TierConfigMapTmp = LinkedHashMap<Int, BallTierConfig>(tierConfigList.size)
        val tierId2RankRewardRuleListMapTmp = LinkedHashMap<Int, List<BallRankRewardRule>>(tierConfigList.size)
        for (tierConfig in tierConfigList) {
            require(
                tierConfig.tierId > 0 &&
                    tierConfig.tierName.isNotBlank() &&
                    tierConfig.entryBeans >= 0L &&
                    tierConfig.minBeans >= tierConfig.entryBeans &&
                    tierConfig.roundDurationSec in 30..1800 &&
                    tierConfig.targetPlayerCount in 4..200 &&
                    tierConfig.matchWaitSec in 1..60 &&
                    tierConfig.mapSize in 1600..10000 &&
                    tierConfig.foodCount in 100..5000 &&
                    tierConfig.virusCount in 4..100 &&
                    tierConfig.bottomHalfScoreDelta <= 0,
            ) {
                "球球大作战场次配置非法: tierId=${tierConfig.tierId}"
            }
            val parsedRules = parseRankRewards(tierConfig.tierId, tierConfig.rankRewards)
            tierId2TierConfigMapTmp[tierConfig.tierId] = tierConfig
            tierId2RankRewardRuleListMapTmp[tierConfig.tierId] = parsedRules
        }

        val enabledTierListTmp = tierConfigList
            .filter { it.enabled }
            .sortedWith(compareBy({ it.sortOrder }, { it.tierId }))
        require(enabledTierListTmp.isNotEmpty()) { "球球大作战至少需要启用 1 个场次" }

        val globalConfig = tables.tbGlobalConfig.data()
        val baseMassTmp = globalConfig.ballBaseMass
        val baseSpeedTmp = globalConfig.ballBaseSpeed
        val minSpeedTmp = globalConfig.ballMinSpeed
        val maxCellsTmp = globalConfig.ballMaxCells
        val respawnSecTmp = globalConfig.ballRespawnSec
        val freeDailyRewardLimitTmp = globalConfig.ballFreeDailyRewardLimit

        require(baseMassTmp in 10..200) { "球球初始质量配置非法: $baseMassTmp" }
        require(baseSpeedTmp in 100..1200) { "球球基础移速配置非法: $baseSpeedTmp" }
        require(minSpeedTmp in 40..baseSpeedTmp) { "球球最低移速配置非法: $minSpeedTmp" }
        require(maxCellsTmp in 2..32) { "球球最大分身数配置非法: $maxCellsTmp" }
        require(respawnSecTmp in 1..15) { "球球复活倒计时配置非法: $respawnSecTmp" }
        require(freeDailyRewardLimitTmp in 1..100) { "球球免费场日领奖上限配置非法: $freeDailyRewardLimitTmp" }

        tierId2TierConfigMap = tierId2TierConfigMapTmp
        enabledTierList = enabledTierListTmp
        tierId2RankRewardRuleListMap = tierId2RankRewardRuleListMapTmp
        baseMass = baseMassTmp
        baseSpeed = baseSpeedTmp
        minSpeed = minSpeedTmp
        maxCells = maxCellsTmp
        respawnSec = respawnSecTmp
        freeDailyRewardLimit = freeDailyRewardLimitTmp
    }

    /*
     功能：获取已启用的球球场次配置。
     */
    fun getEnabledTier(tierId: Int): BallTierConfig? {
        val tierConfig = tierId2TierConfigMap[tierId] ?: return null
        return if (tierConfig.enabled) {
            tierConfig
        } else {
            null
        }
    }

    /*
     功能：按场次 ID 获取场次配置（不限启用状态）。
     */
    fun getTierById(tierId: Int): BallTierConfig? {
        return tierId2TierConfigMap[tierId]
    }

    /*
     功能：根据场次、最终名次与房内总人数计算局终豆子奖励、竞技积分变动与掉落宝箱。
     */
    fun resolveRankReward(tierId: Int, rank: Int, totalPlayers: Int): BallRankRewardRule {
        val tierConfig = tierId2TierConfigMap[tierId]
            ?: return BallRankRewardRule(rank, rank, 0L, 0, 0, 0L)
        val rules = tierId2RankRewardRuleListMap[tierId].orEmpty()
        for (rule in rules) {
            if (rank in rule.minRank..rule.maxRank) {
                return rule
            }
        }
        val halfThreshold = (totalPlayers + 1) / 2
        val penaltyScore = if (rank > halfThreshold) {
            tierConfig.bottomHalfScoreDelta
        } else {
            0
        }
        return BallRankRewardRule(
            minRank = rank,
            maxRank = rank,
            rewardBeans = 0L,
            scoreDelta = penaltyScore,
            rewardItemId = 0,
            rewardItemCount = 0L,
        )
    }

    private fun parseRankRewards(tierId: Int, rawText: String): List<BallRankRewardRule> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            return emptyList()
        }
        val ruleList = ArrayList<BallRankRewardRule>()
        for (segment in trimmed.split(";")) {
            val cleaned = segment.trim()
            if (cleaned.isEmpty()) {
                continue
            }
            val parts = cleaned.split(":")
            require(parts.size == 4) { "球球奖励配置格式非法: tierId=$tierId, segment=$cleaned" }
            val rankRangeParts = parts[0].split("-")
            val minRank: Int
            val maxRank: Int
            if (rankRangeParts.size == 1) {
                minRank = rankRangeParts[0].toInt()
                maxRank = minRank
            } else if (rankRangeParts.size == 2) {
                minRank = rankRangeParts[0].toInt()
                maxRank = rankRangeParts[1].toInt()
            } else {
                throw IllegalArgumentException("球球奖励名次区间非法: tierId=$tierId, segment=$cleaned")
            }
            val rewardBeans = parts[1].toLong()
            val scoreDelta = parts[2].toInt()
            val rewardItemId = parts[3].toInt()
            val rewardItemCount = if (rewardItemId > 0) 1L else 0L
            require(minRank > 0 && maxRank >= minRank && rewardBeans >= 0L && rewardItemId >= 0) {
                "球球奖励数值非法: tierId=$tierId, segment=$cleaned"
            }
            ruleList.add(
                BallRankRewardRule(
                    minRank = minRank,
                    maxRank = maxRank,
                    rewardBeans = rewardBeans,
                    scoreDelta = scoreDelta,
                    rewardItemId = rewardItemId,
                    rewardItemCount = rewardItemCount,
                ),
            )
        }
        return ruleList
    }
}
