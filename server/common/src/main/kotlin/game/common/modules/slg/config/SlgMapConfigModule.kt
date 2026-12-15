package game.common.modules.slg.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.SlgMapObjConfig
import game.common.xls.Tables

/*
 功能：SLG 大地图静态实体（资源田/野怪/Boss/旗帜/关隘/圣坛/王座/遗迹）配置模块（SlgMapObjConfig.xlsx）。
 */
object SlgMapConfigModule : IConfigModule {
    // configId -> 实体配置
    @Volatile
    var configId2ConfigMap: Map<Int, SlgMapObjConfig> = emptyMap()
        private set

    // objType -> 该类型全部配置列表
    @Volatile
    var objType2ConfigListMap: Map<Int, List<SlgMapObjConfig>> = emptyMap()
        private set

    // 需要按 Region 自动刷新的全部实体配置
    @Volatile
    var spawnableConfigList: List<SlgMapObjConfig> = emptyList()
        private set

    override fun loadConfig(tables: Tables) {
        val list = tables.tbSlgMapObjConfig.dataList
        require(list.isNotEmpty()) { "SLG 大地图实体配置表不能为空" }
        val configId2ConfigMapTmp = LinkedHashMap<Int, SlgMapObjConfig>(list.size)
        val objType2ConfigListMapTmp = LinkedHashMap<Int, MutableList<SlgMapObjConfig>>()
        val spawnableListTmp = ArrayList<SlgMapObjConfig>()
        for (cfg in list) {
            require(cfg.configId > 0 && cfg.objType > 0 && cfg.footprint in 1..4) {
                "SLG 大地图实体配置非法: configId=${cfg.configId}"
            }
            configId2ConfigMapTmp[cfg.configId] = cfg
            objType2ConfigListMapTmp.computeIfAbsent(cfg.objType) { ArrayList() }.add(cfg)
            if (cfg.spawnQuotaPerRegion > 0) {
                spawnableListTmp.add(cfg)
            }
        }
        configId2ConfigMap = configId2ConfigMapTmp
        objType2ConfigListMap = objType2ConfigListMapTmp.mapValues { (_, items) -> items.sortedBy { it.level } }
        spawnableConfigList = spawnableListTmp
    }

    /*
     功能：按 configId 获取实体配置。
     */
    fun getConfig(configId: Int): SlgMapObjConfig? {
        return configId2ConfigMap[configId]
    }
}
