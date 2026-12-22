package game.game.modules.shop.manager

import game.common.db.DbPlayer
import game.common.service.IService
import game.common.xls.ShopConfig
import game.proto.ErrorCode
import game.proto.ShopBuyResp
import game.proto.ShopItem
import game.proto.ShopListResp
import game.proto.ShopShelf
import game.proto.ShopShelfPush

/** 组装当前玩家看到的商城商品、额度和下行消息，不修改主档。 */
object ShopProtoManager : IService {
    /*
     功能：组装商城列表查询响应协议。
     */
    fun toShopListResponse(playerShopShelf: ShopShelf): ShopListResp =
        // 1. 将商城货架视图包装为列表查询响应协议
        ShopListResp.newBuilder().setShelf(playerShopShelf).build()

    /*
     功能：组装商城货架主动推送协议。
     */
    fun toShopShelfPush(playerShopShelf: ShopShelf): ShopShelfPush =
        ShopShelfPush.newBuilder().setShelf(playerShopShelf).build()

    /*
     功能：组装商城购买结果响应协议。
     */
    fun toShopBuyResponse(
        purchaseCode: ErrorCode,
        addedBeans: Long,
        playerShopShelf: ShopShelf,
        addedItemId: Int = 0,
        addedItemCount: Long = 0L,
    ): ShopBuyResp =
        ShopBuyResp.newBuilder()
            .setCode(purchaseCode)
            .setAddedBeans(addedBeans)
            .setAddedItemId(addedItemId)
            .setAddedItemCount(addedItemCount)
            .setShelf(playerShopShelf)
            .build()

    /*
     功能：根据玩家当日已购次数与商品配置组装商城货架视图。
     */
    fun toPlayerShopShelf(dbPlayer: DbPlayer, businessDay: String, shopConfigs: Collection<ShopConfig>): ShopShelf {
        // 1. 初始化营业日货架构造器并读取玩家当日已购次数表
        val shopShelfBuilder = ShopShelf.newBuilder().setDay(businessDay)
        val shopId2PurchasedCountMap = dbPlayer.shopPurchases[businessDay].orEmpty()
        // 2. 遍历全部商品配置并组装各商品限购与奖励详情
        for (shopConfig in shopConfigs) {
            val shopItem = ShopItem.newBuilder()
                .setShopId(shopConfig.shopId)
                .setName(shopConfig.name)
                .setIconKey(shopConfig.iconKey)
                .setPriceFen(shopConfig.priceFen)
                .setBeans(shopConfig.beans)
                .setDailyLimit(shopConfig.dailyLimit)
                .setPurchased(shopId2PurchasedCountMap[shopConfig.shopId] ?: 0)
                .setRewardItemId(shopConfig.rewardItemId)
                .setRewardItemCount(shopConfig.rewardItemCount)
                .build()
            shopShelfBuilder.addItems(shopItem)
        }
        return shopShelfBuilder.build()
    }
}
