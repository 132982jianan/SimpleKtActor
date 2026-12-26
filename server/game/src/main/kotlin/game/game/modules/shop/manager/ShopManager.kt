package game.game.modules.shop.manager

import game.common.service.IService
import game.common.xls.ShopConfig
import game.game.modules.player.actor.PlayerActorState
import game.proto.ErrorCode
import game.proto.ShopBuyReq

/** 调用方持有玩家邮箱；日期和配置在一次请求中各采样一次。 */
object ShopManager : IService {
    /*
     功能：校验商城商品信息、每日限购与豆子溢出边界，并扣减额度发放豆子。
     */
    fun handleShopBuy(
        playerActorState: PlayerActorState,
        shopBuyRequest: ShopBuyReq,
        businessDay: String,
        shopId2ShopConfigMap: Map<Int, ShopConfig>,
    ): ErrorCode {
        // 1. 校验商品配置、客户端货架快照一致性与当日限购次数
        val shopConfig = shopId2ShopConfigMap[shopBuyRequest.shopId]
        val dbPlayer = playerActorState.dbPlayer
        val shopId2PurchasedCountMap = dbPlayer.shopPurchases[businessDay].orEmpty()
        val purchasedTodayCount = shopId2PurchasedCountMap[shopBuyRequest.shopId] ?: 0
        if (shopConfig == null || shopBuyRequest.day != businessDay || shopBuyRequest.priceFen != shopConfig.priceFen || shopBuyRequest.beans != shopConfig.beans) {
            return ErrorCode.ShopOfferChanged
        } else if (purchasedTodayCount >= shopConfig.dailyLimit) {
            return ErrorCode.ShopDailyLimit
        } else if (shopBuyRequest.purchased != purchasedTodayCount) {
            return ErrorCode.ShopOfferChanged
        }
        // 2. 校验欢乐豆数值上界防止溢出
        if (dbPlayer.beans > Long.MAX_VALUE - shopConfig.beans) {
            return ErrorCode.ErrInvalidParam
        }
        // 3. 累加当日购买计数并将所购欢乐豆入账至玩家主档
        val updatedShopId2PurchasedCountMap = shopId2PurchasedCountMap + (shopConfig.shopId to purchasedTodayCount + 1)
        playerActorState.dbPlayer = dbPlayer.withBeans(dbPlayer.beans + shopConfig.beans).copy(
            shopPurchases = dbPlayer.shopPurchases + (businessDay to updatedShopId2PurchasedCountMap),
        )
        return ErrorCode.ErrOk
    }
}
