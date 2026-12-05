package game.common.modules.mj.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.MjTierConfig
import game.common.xls.Tables

/**
 * 经典大众麻将多场次与局内规则参数配置模块，启动与热重载共用同一套加载校验。
 */
object MjConfigModule : IConfigModule {
    // 场次 ID -> 场次配置
    @Volatile
    var tierId2TierConfigMap: Map<Int, MjTierConfig> = emptyMap()
        private set

    // 按展示顺序排列的已启用场次列表
    @Volatile
    var enabledTierList: List<MjTierConfig> = emptyList()
        private set

    // 出牌倒计时（秒）
    @Volatile
    var discardTimeoutSec: Int = 15
        private set

    // 吃/碰/杠/胡响应窗口倒计时（秒）
    @Volatile
    var claimTimeoutSec: Int = 10
        private set

    // 托管自动代打延迟（毫秒）
    @Volatile
    var trusteeDelayMs: Int = 1200
        private set

    override fun loadConfig(tables: Tables) {
        val tierConfigList = tables.tbMjTierConfig.dataList
        require(tierConfigList.isNotEmpty()) { "麻将场次配置表不能为空" }
        require(tierConfigList.map { it.tierId }.distinct().size == tierConfigList.size) {
            "麻将场次配置存在重复 tierId"
        }

        val tierId2ConfigMapTmp = LinkedHashMap<Int, MjTierConfig>(tierConfigList.size)
        for (tierConfig in tierConfigList) {
            require(
                tierConfig.tierId > 0 &&
                    tierConfig.name.isNotBlank() &&
                    tierConfig.baseScore > 0L &&
                    tierConfig.minBeans >= 0L &&
                    (tierConfig.maxBeans == 0L || tierConfig.maxBeans >= tierConfig.minBeans) &&
                    tierConfig.maxMultiplier >= 1 &&
                    tierConfig.scoreWinDelta >= 0 &&
                    tierConfig.scoreLoseDelta <= 0,
            ) {
                "麻将场次配置无效: tierId=${tierConfig.tierId}"
            }
            tierId2ConfigMapTmp[tierConfig.tierId] = tierConfig
        }

        val enabledTierListTmp = tierConfigList
            .filter { it.enabled }
            .sortedWith(compareBy({ it.sortOrder }, { it.tierId }))
        require(enabledTierListTmp.isNotEmpty()) { "麻将至少需要启用 1 个场次" }

        val globalConfig = tables.tbGlobalConfig.data()
        val discardTimeoutSecTmp = globalConfig.mjDiscardTimeoutSec
        val claimTimeoutSecTmp = globalConfig.mjClaimTimeoutSec
        val trusteeDelayMsTmp = globalConfig.mjTrusteeDelayMs
        require(discardTimeoutSecTmp in 5..120) { "麻将出牌倒计时配置非法: $discardTimeoutSecTmp" }
        require(claimTimeoutSecTmp in 3..60) { "麻将响应窗口倒计时配置非法: $claimTimeoutSecTmp" }
        require(trusteeDelayMsTmp in 100..10_000) { "麻将托管延迟配置非法: $trusteeDelayMsTmp" }

        tierId2TierConfigMap = tierId2ConfigMapTmp
        enabledTierList = enabledTierListTmp
        discardTimeoutSec = discardTimeoutSecTmp
        claimTimeoutSec = claimTimeoutSecTmp
        trusteeDelayMs = trusteeDelayMsTmp
    }

    fun getEnabledTier(tierId: Int): MjTierConfig? {
        val tierConfig = tierId2TierConfigMap[tierId] ?: return null
        return if (tierConfig.enabled) {
            tierConfig
        } else {
            null
        }
    }

    fun getTierById(tierId: Int): MjTierConfig? {
        return tierId2TierConfigMap[tierId]
    }
}
