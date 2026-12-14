package game.common.modules.shop.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.ShopConfig
import game.common.xls.Tables

object ShopConfigModule : IConfigModule {
    @Volatile
    var shopId2ShopConfigMap: Map<Int, ShopConfig> = emptyMap()
        private set

    override fun loadConfig(tables: Tables) {
        val shopId2ShopConfigMapTmp = linkedMapOf<Int, ShopConfig>()
        for (product in tables.tbShopConfig.dataList.sortedWith(compareBy({ it.sortOrder }, { it.shopId }))) {
            require(product.shopId > 0 && product.name.isNotBlank() && product.iconKey.isNotBlank()) {
                "商城商品编号、名称或插画无效: ${product.shopId}"
            }
            require(
                product.priceFen >= 0 &&
                    product.beans >= 0L &&
                    product.rewardItemId >= 0 &&
                    product.rewardItemCount >= 0L &&
                    (product.beans > 0L || (product.rewardItemId > 0 && product.rewardItemCount > 0L)) &&
                    product.dailyLimit > 0,
            ) {
                "商城价格、奖励或日限购无效: ${product.shopId}"
            }
            require(shopId2ShopConfigMapTmp.put(product.shopId, product) == null) {
                "商城商品编号重复: ${product.shopId}"
            }
        }
        shopId2ShopConfigMap = shopId2ShopConfigMapTmp
    }
}
