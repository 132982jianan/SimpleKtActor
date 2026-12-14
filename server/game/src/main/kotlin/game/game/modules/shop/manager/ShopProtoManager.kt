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
    fun toShopListResponse(playerShopShelf: ShopShelf): ShopListResp =
        ShopListResp.newBuilder().setShelf(playerShopShelf).build()

    fun toShopShelfPush(playerShopShelf: ShopShelf): ShopShelfPush =
        ShopShelfPush.newBuilder().setShelf(playerShopShelf).build()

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

    fun toPlayerShopShelf(dbPlayer: DbPlayer, businessDay: String, shopConfigs: Collection<ShopConfig>): ShopShelf {
        val shopShelfBuilder = ShopShelf.newBuilder().setDay(businessDay)
        val shopId2PurchasedCountMap = dbPlayer.shopPurchases[businessDay].orEmpty()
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
