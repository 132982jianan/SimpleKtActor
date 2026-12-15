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
        val list = tables.tbSlgHeroConfig.dataList
        require(list.isNotEmpty()) { "SLG 英雄配置表不能为空" }
        val heroId2ConfigMapTmp = LinkedHashMap<Int, SlgHeroConfig>(list.size)
        for (cfg in list) {
            require(cfg.heroId > 0 && cfg.name.isNotBlank() && cfg.baseLeadCap > 0) {
                "SLG 英雄配置非法: heroId=${cfg.heroId}"
            }
            heroId2ConfigMapTmp[cfg.heroId] = cfg
        }
        heroId2ConfigMap = heroId2ConfigMapTmp
        allHeroList = list.sortedBy { it.heroId }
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
        val cfg = heroId2ConfigMap[heroId] ?: return 2000
        return cfg.baseLeadCap + (level - 1).coerceAtLeast(0) * cfg.leadCapPerLv + (star - 1).coerceAtLeast(0) * cfg.leadCapPerStar
    }
}
