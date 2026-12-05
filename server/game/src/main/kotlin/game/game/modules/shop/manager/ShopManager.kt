package game.game.modules.shop.manager

import game.common.service.IService
import game.common.xls.ShopConfig
import game.game.modules.player.model.Player
import game.proto.ErrorCode
import game.proto.ShopBuyReq

/** 调用方持有玩家邮箱；日期和配置在一次请求中各采样一次。 */
object ShopManager : IService {
    fun handleShopBuy(
        player: Player, shopBuyRequest: ShopBuyReq, businessDay: String, shopId2ShopConfigMap: Map<Int, ShopConfig>,
    ): ErrorCode {
        val shopConfig = shopId2ShopConfigMap[shopBuyRequest.shopId]
        val dbPlayer = player.dbPlayer
        val shopId2PurchasedCountMap = dbPlayer.shopPurchases[businessDay].orEmpty()
        val purchasedTodayCount = shopId2PurchasedCountMap[shopBuyRequest.shopId] ?: 0
        if (shopConfig == null || shopBuyRequest.day != businessDay || shopBuyRequest.priceFen != shopConfig.priceFen || shopBuyRequest.beans != shopConfig.beans) {
            return ErrorCode.ShopOfferChanged
        } else if (purchasedTodayCount >= shopConfig.dailyLimit) {
            return ErrorCode.ShopDailyLimit
        } else if (shopBuyRequest.purchased != purchasedTodayCount) {
            return ErrorCode.ShopOfferChanged
        }
        if (dbPlayer.beans > Long.MAX_VALUE - shopConfig.beans) {
            return ErrorCode.ErrInvalidParam
        }
        val updatedShopId2PurchasedCountMap = shopId2PurchasedCountMap + (shopConfig.shopId to purchasedTodayCount + 1)
        player.dbPlayer = dbPlayer.copy(
            beans = dbPlayer.beans + shopConfig.beans,
            shopPurchases = dbPlayer.shopPurchases + (businessDay to updatedShopId2PurchasedCountMap),
        )
        return ErrorCode.ErrOk
    }
}
