package game.common.modules.friend.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.Tables

/** 好友推荐、送礼与领取规则配置。 */
object FriendConfigModule : IConfigModule {
    // 好友单次送礼与领礼豆子数
    @Volatile
    var friendGiftBeans: Long = 0L
        private set

    // 好友每日送礼上限次数
    @Volatile
    var friendDailySendLimit: Int = 0
        private set

    // 好友每日领礼上限次数
    @Volatile
    var friendDailyClaimLimit: Int = 0
        private set

    // 推荐好友单次返回数量
    @Volatile
    var friendRecommendCount: Int = 0
        private set

    override fun loadConfig(tables: Tables) {
        val globalConfig = tables.tbGlobalConfig.data()
        val friendGiftBeansTmp = globalConfig.friendGiftBeans
        val friendDailySendLimitTmp = globalConfig.friendDailySendLimit
        val friendDailyClaimLimitTmp = globalConfig.friendDailyClaimLimit
        val friendRecommendCountTmp = globalConfig.friendRecommendCount
        require(friendRecommendCountTmp >= 0 && friendDailySendLimitTmp >= 0 && friendDailyClaimLimitTmp >= 0) {
            "好友推荐数和每日次数不能为负"
        }
        require(friendGiftBeansTmp >= 0) {
            "送礼与领礼奖励不能为负"
        }
        friendGiftBeans = friendGiftBeansTmp
        friendDailySendLimit = friendDailySendLimitTmp
        friendDailyClaimLimit = friendDailyClaimLimitTmp
        friendRecommendCount = friendRecommendCountTmp
    }
}
