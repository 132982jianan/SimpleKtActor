package game.common.modules.fish.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.FishCannonConfig
import game.common.xls.FishShopConfig
import game.common.xls.FishSpeciesConfig
import game.common.xls.FishTierConfig
import game.common.xls.Tables
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/*
 功能：多人在线捕鱼全套配置模块（场次、炮台、鱼种与特技、弹药商店及全局参数），启动与热重载共用同一套加载校验。
 */
object FishConfigModule : IConfigModule {
    const val REWARD_MODE_LAST_HIT = 1
    const val REWARD_MODE_SPLIT_BOSS = 2

    const val SPECIAL_NONE = 0
    const val SPECIAL_LIGHTNING = 1
    const val SPECIAL_FREEZE = 2
    const val SPECIAL_BOMB = 3

    // 场次 ID -> 场次配置
    @Volatile
    var tierId2TierConfigMap: Map<Int, FishTierConfig> = emptyMap()
        private set

    // 按展示顺序排列的已启用场次列表
    @Volatile
    var enabledTierList: List<FishTierConfig> = emptyList()
        private set

    // 炮台倍率 -> 炮台配置
    @Volatile
    var cannonLevel2CannonConfigMap: Map<Int, FishCannonConfig> = emptyMap()
        private set

    // 按倍率升序排列的炮台配置列表
    @Volatile
    var sortedCannonList: List<FishCannonConfig> = emptyList()
        private set

    // 鱼种 ID -> 鱼种配置
    @Volatile
    var speciesId2SpeciesConfigMap: Map<Int, FishSpeciesConfig> = emptyMap()
        private set

    // 全部鱼种配置列表
    @Volatile
    var allSpeciesList: List<FishSpeciesConfig> = emptyList()
        private set

    // 弹药商品 ID -> 弹药商品配置
    @Volatile
    var packId2ShopConfigMap: Map<Int, FishShopConfig> = emptyMap()
        private set

    // 按展示顺序排列的已启用弹药商品列表
    @Volatile
    var enabledShopList: List<FishShopConfig> = emptyList()
        private set

    // 在座断线重连保护秒数
    @Volatile
    var disconnectGraceSec: Int = 30
        private set

    // 在座无开火自动起立观战秒数
    @Volatile
    var afkStandUpSec: Int = 120
        private set

    // 全空房间自动回收销毁秒数
    @Volatile
    var emptyRoomRecycleSec: Int = 60
        private set

    // 鱼潮来袭触发间隔秒数
    @Volatile
    var tideIntervalSec: Int = 150
        private set

    // 冰冻水母定身时长（毫秒）
    @Volatile
    var freezeDurationMs: Int = 5000
        private set

    // 子弹最大碰壁反弹次数
    @Volatile
    var bulletMaxBounces: Int = 5
        private set

    // 单座位同屏最大在飞子弹数
    @Volatile
    var maxActiveBulletsPerSeat: Int = 15
        private set

    // 捕鱼豆子收益批量回写 Game 间隔（毫秒）
    @Volatile
    var rewardSyncIntervalMs: Int = 2000
        private set

    override fun loadConfig(tables: Tables) {
        val cannonConfigList = tables.tbFishCannonConfig.dataList
        require(cannonConfigList.isNotEmpty()) { "捕鱼炮台配置表不能为空" }
        require(cannonConfigList.map { it.cannonLevel }.distinct().size == cannonConfigList.size) {
            "捕鱼炮台配置存在重复 cannonLevel"
        }
        val cannonLevel2CannonConfigMapTmp = LinkedHashMap<Int, FishCannonConfig>(cannonConfigList.size)
        for (cannonConfig in cannonConfigList) {
            require(
                cannonConfig.cannonLevel > 0 &&
                    cannonConfig.name.isNotBlank() &&
                    cannonConfig.bulletCost > 0 &&
                    cannonConfig.damage > 0 &&
                    cannonConfig.fireCooldownMs in 50..5000 &&
                    cannonConfig.bulletSpeed in 200..3000 &&
                    cannonConfig.bulletRadius in 2..60 &&
                    cannonConfig.styleKey.isNotBlank(),
            ) {
                "捕鱼炮台配置无效: cannonLevel=${cannonConfig.cannonLevel}"
            }
            cannonLevel2CannonConfigMapTmp[cannonConfig.cannonLevel] = cannonConfig
        }
        val sortedCannonListTmp = cannonConfigList.sortedBy { it.cannonLevel }

        val tierConfigList = tables.tbFishTierConfig.dataList
        require(tierConfigList.isNotEmpty()) { "捕鱼场次配置表不能为空" }
        require(tierConfigList.map { it.tierId }.distinct().size == tierConfigList.size) {
            "捕鱼场次配置存在重复 tierId"
        }
        val tierId2TierConfigMapTmp = LinkedHashMap<Int, FishTierConfig>(tierConfigList.size)
        for (tierConfig in tierConfigList) {
            require(
                tierConfig.tierId > 0 &&
                    tierConfig.name.isNotBlank() &&
                    tierConfig.minCannonLevel > 0 &&
                    tierConfig.maxCannonLevel >= tierConfig.minCannonLevel &&
                    cannonLevel2CannonConfigMapTmp.containsKey(tierConfig.minCannonLevel) &&
                    cannonLevel2CannonConfigMapTmp.containsKey(tierConfig.maxCannonLevel) &&
                    tierConfig.hpScalePct in 10..10_000 &&
                    tierConfig.rewardScalePct in 10..10_000 &&
                    tierConfig.maxSeats == 4 &&
                    tierConfig.maxSpectators in 1..50,
            ) {
                "捕鱼场次配置无效: tierId=${tierConfig.tierId}"
            }
            tierId2TierConfigMapTmp[tierConfig.tierId] = tierConfig
        }
        val enabledTierListTmp = tierConfigList
            .filter { it.enabled }
            .sortedWith(compareBy({ it.sortOrder }, { it.tierId }))
        require(enabledTierListTmp.isNotEmpty()) { "捕鱼至少需要启用 1 个场次" }

        val speciesConfigList = tables.tbFishSpeciesConfig.dataList
        require(speciesConfigList.isNotEmpty()) { "捕鱼鱼种配置表不能为空" }
        require(speciesConfigList.map { it.speciesId }.distinct().size == speciesConfigList.size) {
            "捕鱼鱼种配置存在重复 speciesId"
        }
        val speciesId2SpeciesConfigMapTmp = LinkedHashMap<Int, FishSpeciesConfig>(speciesConfigList.size)
        for (speciesConfig in speciesConfigList) {
            require(
                speciesConfig.speciesId > 0 &&
                    speciesConfig.name.isNotBlank() &&
                    speciesConfig.radius in 8..150 &&
                    speciesConfig.baseHp > 0 &&
                    speciesConfig.baseRewardBeans > 0L &&
                    speciesConfig.rewardMode in setOf(REWARD_MODE_LAST_HIT, REWARD_MODE_SPLIT_BOSS) &&
                    speciesConfig.specialType in setOf(SPECIAL_NONE, SPECIAL_LIGHTNING, SPECIAL_FREEZE, SPECIAL_BOMB) &&
                    speciesConfig.minDurationMs in 1000..60_000 &&
                    speciesConfig.maxDurationMs >= speciesConfig.minDurationMs,
            ) {
                "捕鱼鱼种配置无效: speciesId=${speciesConfig.speciesId}"
            }
            speciesId2SpeciesConfigMapTmp[speciesConfig.speciesId] = speciesConfig
        }

        val shopConfigList = tables.tbFishShopConfig.dataList
        require(shopConfigList.isNotEmpty()) { "捕鱼弹药商店配置表不能为空" }
        require(shopConfigList.map { it.packId }.distinct().size == shopConfigList.size) {
            "捕鱼弹药商店配置存在重复 packId"
        }
        val packId2ShopConfigMapTmp = LinkedHashMap<Int, FishShopConfig>(shopConfigList.size)
        for (shopConfig in shopConfigList) {
            require(
                shopConfig.packId > 0 &&
                    shopConfig.name.isNotBlank() &&
                    shopConfig.costBeans > 0L &&
                    shopConfig.bullets > 0L &&
                    shopConfig.iconKey.isNotBlank(),
            ) {
                "捕鱼弹药商店配置无效: packId=${shopConfig.packId}"
            }
            packId2ShopConfigMapTmp[shopConfig.packId] = shopConfig
        }
        val enabledShopListTmp = shopConfigList
            .filter { it.enabled }
            .sortedWith(compareBy({ it.sortOrder }, { it.packId }))
        require(enabledShopListTmp.isNotEmpty()) { "捕鱼弹药商店至少需要启用 1 个商品" }

        val globalConfig = tables.tbGlobalConfig.data()
        val disconnectGraceSecTmp = globalConfig.fishDisconnectGraceSec
        val afkStandUpSecTmp = globalConfig.fishAfkStandUpSec
        val emptyRoomRecycleSecTmp = globalConfig.fishEmptyRoomRecycleSec
        val tideIntervalSecTmp = globalConfig.fishTideIntervalSec
        val freezeDurationMsTmp = globalConfig.fishFreezeDurationMs
        val bulletMaxBouncesTmp = globalConfig.fishBulletMaxBounces
        val maxActiveBulletsPerSeatTmp = globalConfig.fishMaxActiveBulletsPerSeat
        val rewardSyncIntervalMsTmp = globalConfig.fishRewardSyncIntervalMs

        require(disconnectGraceSecTmp in 5..300) { "捕鱼断线保护时长配置非法: $disconnectGraceSecTmp" }
        require(afkStandUpSecTmp in 15..1800) { "捕鱼挂机起立时长配置非法: $afkStandUpSecTmp" }
        require(emptyRoomRecycleSecTmp in 10..600) { "捕鱼空房回收时长配置非法: $emptyRoomRecycleSecTmp" }
        require(tideIntervalSecTmp in 30..1800) { "捕鱼鱼潮间隔配置非法: $tideIntervalSecTmp" }
        require(freezeDurationMsTmp in 1000..30_000) { "捕鱼冰冻时长配置非法: $freezeDurationMsTmp" }
        require(bulletMaxBouncesTmp in 0..20) { "捕鱼子弹反弹次数配置非法: $bulletMaxBouncesTmp" }
        require(maxActiveBulletsPerSeatTmp in 1..60) { "捕鱼单座最大在飞子弹配置非法: $maxActiveBulletsPerSeatTmp" }
        require(rewardSyncIntervalMsTmp in 200..30_000) { "捕鱼批量收益回写间隔配置非法: $rewardSyncIntervalMsTmp" }

        cannonLevel2CannonConfigMap = cannonLevel2CannonConfigMapTmp
        sortedCannonList = sortedCannonListTmp
        tierId2TierConfigMap = tierId2TierConfigMapTmp
        enabledTierList = enabledTierListTmp
        speciesId2SpeciesConfigMap = speciesId2SpeciesConfigMapTmp
        allSpeciesList = speciesConfigList.sortedBy { it.speciesId }
        packId2ShopConfigMap = packId2ShopConfigMapTmp
        enabledShopList = enabledShopListTmp
        disconnectGraceSec = disconnectGraceSecTmp
        afkStandUpSec = afkStandUpSecTmp
        emptyRoomRecycleSec = emptyRoomRecycleSecTmp
        tideIntervalSec = tideIntervalSecTmp
        freezeDurationMs = freezeDurationMsTmp
        bulletMaxBounces = bulletMaxBouncesTmp
        maxActiveBulletsPerSeat = maxActiveBulletsPerSeatTmp
        rewardSyncIntervalMs = rewardSyncIntervalMsTmp
    }

    /*
     功能：获取已启用的捕鱼场次配置。
     */
    fun getEnabledTier(tierId: Int): FishTierConfig? {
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
    fun getTierById(tierId: Int): FishTierConfig? {
        return tierId2TierConfigMap[tierId]
    }

    /*
     功能：按炮台倍率获取炮台配置。
     */
    fun getCannonByLevel(cannonLevel: Int): FishCannonConfig? {
        return cannonLevel2CannonConfigMap[cannonLevel]
    }

    /*
     功能：判断指定炮台倍率在目标场次是否允许使用。
     */
    fun isCannonAllowedInTier(tierConfig: FishTierConfig, cannonLevel: Int): Boolean {
        if (!cannonLevel2CannonConfigMap.containsKey(cannonLevel)) {
            return false
        }
        return cannonLevel in tierConfig.minCannonLevel..tierConfig.maxCannonLevel
    }

    /*
     功能：按鱼种 ID 获取鱼种配置。
     */
    fun getSpeciesById(speciesId: Int): FishSpeciesConfig? {
        return speciesId2SpeciesConfigMap[speciesId]
    }

    /*
     功能：按弹药包 ID 获取已启用的弹药商店商品配置。
     */
    fun getEnabledShopPack(packId: Int): FishShopConfig? {
        val shopConfig = packId2ShopConfigMap[packId] ?: return null
        return if (shopConfig.enabled) {
            shopConfig
        } else {
            null
        }
    }

    /*
     功能：按场次倍率计算指定鱼种在该场次的实际血量上限。
     */
    fun computeScaledHp(speciesConfig: FishSpeciesConfig, tierConfig: FishTierConfig): Int {
        return max(1, (speciesConfig.baseHp * tierConfig.hpScalePct / 100.0).roundToInt())
    }

    /*
     功能：按场次倍率计算指定鱼种在该场次的实际捕获豆子奖励。
     */
    fun computeScaledReward(speciesConfig: FishSpeciesConfig, tierConfig: FishTierConfig): Long {
        return max(1L, (speciesConfig.baseRewardBeans * tierConfig.rewardScalePct / 100.0).roundToLong())
    }

    /*
     功能：按场次倍率计算特殊鱼（闪电电鳗/爆裂河豚）的实际特技伤害。
     */
    fun computeScaledSpecialDamage(speciesConfig: FishSpeciesConfig, tierConfig: FishTierConfig): Int {
        if (speciesConfig.specialDamage <= 0) {
            return 0
        }
        return max(1, (speciesConfig.specialDamage * tierConfig.hpScalePct / 100.0).roundToInt())
    }

    /*
     功能：获取指定鱼种在目标场次的常规刷鱼权重。
     */
    fun getSpawnWeight(speciesConfig: FishSpeciesConfig, tierId: Int): Int {
        return when (tierId) {
            1 -> speciesConfig.spawnWeightTier1
            2 -> speciesConfig.spawnWeightTier2
            else -> speciesConfig.spawnWeightTier3
        }
    }
}
