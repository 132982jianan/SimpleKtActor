package game.common.modules.auction.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.Tables

/**
 * 拍卖行交易规则配置模块，启动与热重载共用同一套加载与校验逻辑。
 */
object AuctionConfigModule : IConfigModule {
    // 单笔可上架的最小积分
    @Volatile
    var minScore: Int = 10
        private set

    // 单笔可上架的最大积分
    @Volatile
    var maxScore: Int = 50
        private set

    // 每名玩家同时最多允许上架的商品数量
    @Volatile
    var maxListingsPerPlayer: Int = 5
        private set

    // 公共成交记录列表展示条数上限
    @Volatile
    var recordLimit: Int = 50
        private set

    override fun loadConfig(tables: Tables) {
        val globalConfig = tables.tbGlobalConfig.data()
        val minScoreTmp = globalConfig.auctionMinScore
        val maxScoreTmp = globalConfig.auctionMaxScore
        val maxListingsTmp = globalConfig.auctionMaxListingsPerPlayer
        val recordLimitTmp = globalConfig.auctionRecordLimit
        require(minScoreTmp > 0 && maxScoreTmp >= minScoreTmp) {
            "拍卖行积分范围配置无效：minScore=$minScoreTmp, maxScore=$maxScoreTmp"
        }
        require(maxListingsTmp > 0) {
            "拍卖行单人挂单上限配置无效：maxListingsPerPlayer=$maxListingsTmp"
        }
        require(recordLimitTmp > 0) {
            "拍卖行公共成交记录展示条数配置无效：recordLimit=$recordLimitTmp"
        }
        minScore = minScoreTmp
        maxScore = maxScoreTmp
        maxListingsPerPlayer = maxListingsTmp
        recordLimit = recordLimitTmp
    }
}
