package game.common.modules.player.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.Tables

/** 玩家初始资产配置。 */
object PlayerConfigModule : IConfigModule {
    // 玩家初始豆子数
    @Volatile
    var initBeans: Long = 0L
        private set

    // 玩家初始积分
    @Volatile
    var initScore: Int = 0
        private set

    override fun loadConfig(tables: Tables) {
        val globalConfig = tables.tbGlobalConfig.data()
        val initBeansTmp = globalConfig.initBeans
        val initScoreTmp = globalConfig.initScore
        require(initBeansTmp >= 0 && initScoreTmp >= 0) {
            "玩家初始豆数、初始积分不能为负"
        }
        initBeans = initBeansTmp
        initScore = initScoreTmp
    }
}
