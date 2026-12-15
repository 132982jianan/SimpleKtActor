package game.common.modules.slg.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.SlgBuildingConfig
import game.common.xls.Tables

/*
 功能：SLG 内城建筑配置模块（SlgBuildingConfig.xlsx），按 (buildingType, level) 索引升级条件、消耗、耗时与属性加成。
 */
object SlgBuildingConfigModule : IConfigModule {
    // 配置 ID(buildingType * 100 + level) -> 建筑配置
    @Volatile
    var id2ConfigMap: Map<Int, SlgBuildingConfig> = emptyMap()
        private set

    // 建筑类型 -> 最高等级
    @Volatile
    var type2MaxLevelMap: Map<Int, Int> = emptyMap()
        private set

    // 全部有效建筑类型列表
    @Volatile
    var allBuildingTypeList: List<Int> = emptyList()
        private set

    override fun loadConfig(tables: Tables) {
        val list = tables.tbSlgBuildingConfig.dataList
        require(list.isNotEmpty()) { "SLG 建筑配置表不能为空" }
        val id2ConfigMapTmp = LinkedHashMap<Int, SlgBuildingConfig>(list.size)
        val type2MaxLevelMapTmp = LinkedHashMap<Int, Int>()
        for (cfg in list) {
            require(cfg.id > 0 && cfg.buildingType > 0 && cfg.level > 0 && cfg.upgradeSec >= 0) {
                "SLG 建筑配置非法: id=${cfg.id}"
            }
            id2ConfigMapTmp[cfg.id] = cfg
            val prevMax = type2MaxLevelMapTmp[cfg.buildingType] ?: 0
            if (cfg.level > prevMax) {
                type2MaxLevelMapTmp[cfg.buildingType] = cfg.level
            }
        }
        id2ConfigMap = id2ConfigMapTmp
        type2MaxLevelMap = type2MaxLevelMapTmp
        allBuildingTypeList = type2MaxLevelMapTmp.keys.sorted()
    }

    /*
     功能：按建筑类型和等级获取配置记录。
     */
    fun getConfig(buildingType: Int, level: Int): SlgBuildingConfig? {
        return id2ConfigMap[buildingType * 100 + level]
    }

    /*
     功能：获取指定建筑类型的最高可升等级。
     */
    fun getMaxLevel(buildingType: Int): Int {
        return type2MaxLevelMap[buildingType] ?: 0
    }
}
