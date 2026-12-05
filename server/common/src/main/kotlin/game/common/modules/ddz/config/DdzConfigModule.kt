package game.common.modules.ddz.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.DdzTierConfig
import game.common.xls.Tables

/**
 * 斗地主多场次与局内规则参数配置模块，启动与热重载共用同一套加载校验。
 */
object DdzConfigModule : IConfigModule {
    // 场次 ID -> 场次配置
    @Volatile
    var tierId2TierConfigMap: Map<Int, DdzTierConfig> = emptyMap()
        private set

    // 按展示顺序排列的已启用场次列表
    @Volatile
    var enabledTierList: List<DdzTierConfig> = emptyList()
        private set

    // 叫分倒计时（秒）
    @Volatile
    var bidTimeoutSec: Int = 15
        private set

    // 出牌倒计时（秒）
    @Volatile
    var playTimeoutSec: Int = 20
        private set

    // 托管代打延迟（毫秒）
    @Volatile
    var trusteeDelayMs: Int = 1200
        private set

    // 全不叫最大连续流局重发次数
    @Volatile
    var maxRedealCount: Int = 3
        private set

    override fun loadConfig(tables: Tables) {
        val tierConfigList = tables.tbDdzTierConfig.dataList
        require(tierConfigList.isNotEmpty()) { "斗地主场次配置表不能为空" }
        require(tierConfigList.map { it.tierId }.distinct().size == tierConfigList.size) {
            "斗地主场次配置存在重复 tierId"
        }

        val tierId2ConfigMapTmp = LinkedHashMap<Int, DdzTierConfig>(tierConfigList.size)
        for (tierConfig in tierConfigList) {
            require(
                tierConfig.tierId > 0 &&
                    tierConfig.name.isNotBlank() &&
                    tierConfig.baseScore > 0L &&
                    tierConfig.minBeans >= 0L &&
                    (tierConfig.maxBeans == 0L || tierConfig.maxBeans >= tierConfig.minBeans) &&
                    tierConfig.maxMultiplier >= 3 &&
                    tierConfig.scoreWinDelta >= 0 &&
                    tierConfig.scoreLoseDelta <= 0,
            ) {
                "斗地主场次配置无效: tierId=${tierConfig.tierId}"
            }
            tierId2ConfigMapTmp[tierConfig.tierId] = tierConfig
        }

        val enabledTierListTmp = tierConfigList
            .filter { it.enabled }
            .sortedWith(compareBy({ it.sortOrder }, { it.tierId }))
        require(enabledTierListTmp.isNotEmpty()) { "斗地主至少需要启用 1 个场次" }

        val globalConfig = tables.tbGlobalConfig.data()
        val bidTimeoutSecTmp = globalConfig.ddzBidTimeoutSec
        val playTimeoutSecTmp = globalConfig.ddzPlayTimeoutSec
        val trusteeDelayMsTmp = globalConfig.ddzTrusteeDelayMs
        val maxRedealCountTmp = globalConfig.ddzMaxRedealCount
        require(bidTimeoutSecTmp in 3..120) { "斗地主叫分倒计时配置非法: $bidTimeoutSecTmp" }
        require(playTimeoutSecTmp in 5..120) { "斗地主出牌倒计时配置非法: $playTimeoutSecTmp" }
        require(trusteeDelayMsTmp in 100..10_000) { "斗地主托管延迟配置非法: $trusteeDelayMsTmp" }
        require(maxRedealCountTmp in 1..10) { "斗地主最大重发次数配置非法: $maxRedealCountTmp" }

        tierId2TierConfigMap = tierId2ConfigMapTmp
        enabledTierList = enabledTierListTmp
        bidTimeoutSec = bidTimeoutSecTmp
        playTimeoutSec = playTimeoutSecTmp
        trusteeDelayMs = trusteeDelayMsTmp
        maxRedealCount = maxRedealCountTmp
    }

    fun getEnabledTier(tierId: Int): DdzTierConfig? {
        val tierConfig = tierId2TierConfigMap[tierId] ?: return null
        return if (tierConfig.enabled) {
            tierConfig
        } else {
            null
        }
    }

    fun getTierById(tierId: Int): DdzTierConfig? {
        return tierId2TierConfigMap[tierId]
    }
}
