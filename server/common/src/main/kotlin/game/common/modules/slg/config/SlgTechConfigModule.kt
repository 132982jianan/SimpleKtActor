package game.common.modules.slg.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.SlgTechConfig
import game.common.xls.Tables

/*
 功能：SLG 学院科技与联盟科技配置模块（SlgTechConfig.xlsx）。
 */
object SlgTechConfigModule : IConfigModule {
    const val CATEGORY_ECONOMY = 1
    const val CATEGORY_MILITARY = 2
    const val CATEGORY_ALLIANCE = 3

    // 科技 ID -> 科技配置
    @Volatile
    var techId2ConfigMap: Map<Int, SlgTechConfig> = emptyMap()
        private set

    // 全部科技列表
    @Volatile
    var allTechList: List<SlgTechConfig> = emptyList()
        private set

    override fun loadConfig(tables: Tables) {
        val list = tables.tbSlgTechConfig.dataList
        require(list.isNotEmpty()) { "SLG 科技配置表不能为空" }
        val techId2ConfigMapTmp = LinkedHashMap<Int, SlgTechConfig>(list.size)
        for (cfg in list) {
            require(cfg.techId > 0 && cfg.maxLevel > 0 && cfg.category in 1..3) {
                "SLG 科技配置非法: techId=${cfg.techId}"
            }
            techId2ConfigMapTmp[cfg.techId] = cfg
        }
        techId2ConfigMap = techId2ConfigMapTmp
        allTechList = list.sortedBy { it.techId }
    }

    /*
     功能：按科技 ID 获取科技配置。
     */
    fun getConfig(techId: Int): SlgTechConfig? {
        return techId2ConfigMap[techId]
    }
}
