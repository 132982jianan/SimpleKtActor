package game.common.modules.slg.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.SlgKvkConfig
import game.common.xls.Tables

/*
 功能：SLG 跨服 KvK 赛季周期与奖励配置模块（SlgKvkConfig.xlsx）。
 */
object SlgKvkConfigModule : IConfigModule {
    // 赛季 ID -> 赛季配置
    @Volatile
    var seasonId2ConfigMap: Map<Int, SlgKvkConfig> = emptyMap()
        private set

    // 默认生效赛季配置
    @Volatile
    lateinit var defaultSeasonConfig: SlgKvkConfig
        private set

    override fun loadConfig(tables: Tables) {
        val list = tables.tbSlgKvkConfig.dataList
        require(list.isNotEmpty()) { "SLG KvK 配置表不能为空" }
        val seasonId2ConfigMapTmp = LinkedHashMap<Int, SlgKvkConfig>(list.size)
        for (cfg in list) {
            require(cfg.seasonId > 0 && cfg.kvkMapId > 0) { "SLG KvK 配置非法: seasonId=${cfg.seasonId}" }
            seasonId2ConfigMapTmp[cfg.seasonId] = cfg
        }
        seasonId2ConfigMap = seasonId2ConfigMapTmp
        defaultSeasonConfig = list.first()
    }

    /*
     功能：按赛季 ID 获取 KvK 配置。
     */
    fun getSeason(seasonId: Int): SlgKvkConfig? {
        return seasonId2ConfigMap[seasonId]
    }
}
