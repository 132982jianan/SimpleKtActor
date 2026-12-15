package game.common.modules.slg.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.Tables

/*
 功能：SLG 全局参数配置模块（地图尺寸、分块数、AOI 桶尺寸、迁服冷却、道具 ID、体力与初始资源），启动与热重载共用。
 */
object SlgConfigModule : IConfigModule {
    const val ITEM_SPEEDUP_5M = 50001
    const val ITEM_SPEEDUP_15M = 50002
    const val ITEM_SPEEDUP_60M = 50003
    const val ITEM_MARCH_SPEEDUP = 50011
    const val ITEM_SHIELD_8H = 50101
    const val ITEM_SHIELD_24H = 50102
    const val ITEM_RELOCATE_RANDOM = 50201
    const val ITEM_RELOCATE_TARGET = 50202
    const val ITEM_RELOCATE_NOVICE = 50203
    const val ITEM_STAMINA_POTION = 50301
    const val ITEM_HERO_EXP_BOOK = 50501
    const val ITEM_HERO_TOKEN = 50502

    @Volatile
    var mapSize: Int = 600
        private set

    @Volatile
    var regionGridCount: Int = 6
        private set

    @Volatile
    var aoiCellSize: Int = 20
        private set

    @Volatile
    var migrateCooldownSec: Int = 60
        private set

    @Volatile
    var migrateItemId: Int = 50401
        private set

    @Volatile
    var kvkTeleportItemId: Int = 50402
        private set

    @Volatile
    var staminaMax: Int = 200
        private set

    @Volatile
    var staminaRecoverSec: Int = 180
        private set

    @Volatile
    var initFood: Long = 50000L
        private set

    @Volatile
    var initWood: Long = 50000L
        private set

    @Volatile
    var initStone: Long = 30000L
        private set

    @Volatile
    var initGold: Long = 20000L
        private set

    @Volatile
    var defaultSectorCount: Int = 3
        private set

    val regionSize: Int
        get() = mapSize / regionGridCount

    override fun loadConfig(tables: Tables) {
        val global = tables.tbGlobalConfig.data()
        val mapSizeTmp = global.slgMapSize
        val regionGridCountTmp = global.slgRegionGridCount
        val aoiCellSizeTmp = global.slgAoiCellSize
        require(mapSizeTmp in 100..2400) { "SLG 地图尺寸非法: $mapSizeTmp" }
        require(regionGridCountTmp in 2..12 && mapSizeTmp % regionGridCountTmp == 0) {
            "SLG 分块数非法: mapSize=$mapSizeTmp, regionGridCount=$regionGridCountTmp"
        }
        val regionSizeTmp = mapSizeTmp / regionGridCountTmp
        require(aoiCellSizeTmp in 5..regionSizeTmp && regionSizeTmp % aoiCellSizeTmp == 0) {
            "SLG AOI 桶尺寸非法: regionSize=$regionSizeTmp, aoiCellSize=$aoiCellSizeTmp"
        }
        require(global.slgDefaultSectorCount in 3..20) { "SLG 默认区服数量需在 3..20 之间" }

        mapSize = mapSizeTmp
        regionGridCount = regionGridCountTmp
        aoiCellSize = aoiCellSizeTmp
        migrateCooldownSec = global.slgMigrateCooldownSec.coerceAtLeast(0)
        migrateItemId = global.slgMigrateItemId
        kvkTeleportItemId = global.slgKvkTeleportItemId
        staminaMax = global.slgStaminaMax.coerceAtLeast(50)
        staminaRecoverSec = global.slgStaminaRecoverSec.coerceAtLeast(10)
        initFood = global.slgInitFood.coerceAtLeast(0L)
        initWood = global.slgInitWood.coerceAtLeast(0L)
        initStone = global.slgInitStone.coerceAtLeast(0L)
        initGold = global.slgInitGold.coerceAtLeast(0L)
        defaultSectorCount = global.slgDefaultSectorCount
    }
}
