package game.common.modules.slg.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.SlgUnitConfig
import game.common.xls.Tables

/*
 功能：SLG 四大兵种 T1~T4 属性、射程、移速、负重与兵种克制配置模块（SlgUnitConfig.xlsx）。
 */
object SlgUnitConfigModule : IConfigModule {
    // 兵种 ID -> 兵种配置
    @Volatile
    var unitId2ConfigMap: Map<Int, SlgUnitConfig> = emptyMap()
        private set

    // 全部兵种配置列表
    @Volatile
    var allUnitList: List<SlgUnitConfig> = emptyList()
        private set

    override fun loadConfig(tables: Tables) {
        val list = tables.tbSlgUnitConfig.dataList
        require(list.isNotEmpty()) { "SLG 兵种配置表不能为空" }
        val unitId2ConfigMapTmp = LinkedHashMap<Int, SlgUnitConfig>(list.size)
        for (cfg in list) {
            require(cfg.unitId > 0 && cfg.unitClass in 1..4 && cfg.tier in 1..4 && cfg.attackRangeX100 > 0) {
                "SLG 兵种配置非法: unitId=${cfg.unitId}"
            }
            unitId2ConfigMapTmp[cfg.unitId] = cfg
        }
        unitId2ConfigMap = unitId2ConfigMapTmp
        allUnitList = list.sortedBy { it.unitId }
    }

    /*
     功能：按兵种 ID 获取兵种配置。
     */
    fun getConfig(unitId: Int): SlgUnitConfig? {
        return unitId2ConfigMap[unitId]
    }

    /*
     功能：计算攻方兵种对守方兵种的克制倍率（万分比，10000 表示 1.0x，11500 表示 +15%）。
     */
    fun counterMultiplierBp(attackerClass: Int, defenderClass: Int): Int {
        if (attackerClass == 1 && defenderClass == 2) {
            return 11500
        }
        if (attackerClass == 2 && (defenderClass == 3 || defenderClass == 4)) {
            return 11500
        }
        if ((attackerClass == 3 || attackerClass == 4) && defenderClass == 1) {
            return 11500
        }
        return 10000
    }
}
