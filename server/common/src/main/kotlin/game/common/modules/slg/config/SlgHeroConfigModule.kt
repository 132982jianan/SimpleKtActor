package game.common.modules.slg.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.SlgHeroConfig
import game.common.xls.Tables

/*
 功能：SLG 奇幻英雄基础成长、专精兵种与绑定技能配置模块（SlgHeroConfig.xlsx）。
 */
object SlgHeroConfigModule : IConfigModule {
    // 英雄 ID -> 英雄配置
    @Volatile
    var heroId2ConfigMap: Map<Int, SlgHeroConfig> = emptyMap()
        private set

    // 全部英雄配置列表
    @Volatile
    var allHeroList: List<SlgHeroConfig> = emptyList()
        private set

    override fun loadConfig(tables: Tables) {
        val heroConfigList = tables.tbSlgHeroConfig.dataList
        require(heroConfigList.isNotEmpty()) { "SLG 英雄配置表不能为空" }
        val tempHeroId2ConfigMap = LinkedHashMap<Int, SlgHeroConfig>(heroConfigList.size)
        for (heroConfig in heroConfigList) {
            require(heroConfig.heroId > 0 && heroConfig.name.isNotBlank() && heroConfig.baseLeadCap > 0) {
                "SLG 英雄配置非法: heroId=${heroConfig.heroId}"
            }
            tempHeroId2ConfigMap[heroConfig.heroId] = heroConfig
        }
        heroId2ConfigMap = tempHeroId2ConfigMap
        allHeroList = heroConfigList.sortedBy { it.heroId }
    }

    /*
     功能：按英雄 ID 获取英雄配置。
     */
    fun getConfig(heroId: Int): SlgHeroConfig? {
        return heroId2ConfigMap[heroId]
    }

    /*
     功能：计算指定等级与星级的英雄单人带兵容量上限。
     */
    fun calcLeadCapacity(heroId: Int, level: Int, star: Int): Int {
        val heroConfig = heroId2ConfigMap[heroId] ?: return 2000
        return heroConfig.baseLeadCap + (level - 1).coerceAtLeast(0) * heroConfig.leadCapPerLv +
            (star - 1).coerceAtLeast(0) * heroConfig.leadCapPerStar
    }
}
