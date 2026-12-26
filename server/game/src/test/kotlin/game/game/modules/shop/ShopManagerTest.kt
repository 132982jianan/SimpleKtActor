package game.game.modules.shop

import com.google.gson.JsonParser
import game.common.db.DbPlayer
import game.common.xls.ShopConfig
import game.game.modules.player.actor.PlayerActorState
import game.game.modules.shop.manager.ShopProtoManager
import game.game.modules.shop.manager.ShopManager
import game.proto.ErrorCode
import game.proto.ShopBuyReq
import kotlin.test.Test
import kotlin.test.assertEquals

class ShopManagerTest {
    private val today = "2026-12-04"
    private val tomorrow = "2026-12-05"
    private val playerActorState = PlayerActorState(DbPlayer(1, "shop", 1, "tester", 1000, items = DbPlayer.defaultItems(1000L)), 1)
    private val gift = product(1001, 0, 200, 1)
    private val pouch = product(1002, 500, 50, 3)
    private val shopId2ShopConfigMap = listOf(gift, pouch).associateBy { it.shopId }

    @Test
    fun independentLimitsAndRepeatedConfirmations() {
        assertEquals(ErrorCode.ErrOk, buy(gift, today, 0))
        assertEquals(ErrorCode.ShopDailyLimit, buy(gift, today, 0))
        assertEquals(ErrorCode.ErrOk, buy(pouch, today, 0))
        assertEquals(ErrorCode.ShopOfferChanged, buy(pouch, today, 0))
        assertEquals(ErrorCode.ErrOk, buy(pouch, today, 1))
        assertEquals(ErrorCode.ErrOk, buy(pouch, today, 2))
        assertEquals(ErrorCode.ShopDailyLimit, buy(pouch, today, 3))
        assertEquals(1350L, playerActorState.dbPlayer.beans)
    }

    @Test
    fun midnightAndRewindUseTheCountsOfTheSelectedDay() {
        assertEquals(ErrorCode.ErrOk, buy(gift, today, 0))
        assertEquals(ErrorCode.ShopOfferChanged, buy(gift, tomorrow, 0, quotedDay = today))
        assertEquals(ErrorCode.ErrOk, buy(gift, tomorrow, 0))
        assertEquals(ErrorCode.ShopDailyLimit, buy(gift, today, 1))
        assertEquals(1400L, playerActorState.dbPlayer.beans)
    }

    @Test
    fun reloadKeepsPurchasesAndChecksQuotedAmounts() {
        assertEquals(ErrorCode.ErrOk, buy(pouch, today, 0))
        val raisedLimit = product(1002, 500, 50, 5)
        val refreshed = mapOf(1002 to raisedLimit)
        assertEquals(5, ShopProtoManager.toPlayerShopShelf(playerActorState.dbPlayer, today, refreshed.values).itemsList.single().dailyLimit)
        assertEquals(ErrorCode.ErrOk, buy(pouch, today, 1, catalog = refreshed))
        val loweredLimit = product(1002, 500, 50, 1)
        assertEquals(ErrorCode.ShopDailyLimit, buy(pouch, today, 2, catalog = mapOf(1002 to loweredLimit)))
        assertEquals(ErrorCode.ShopOfferChanged, buy(product(1002, 0, 900, 3), today, 2))
        assertEquals(ErrorCode.ShopOfferChanged, buy(product(9999, 0, 900, 3), today, 0))
        assertEquals(1100L, playerActorState.dbPlayer.beans)
    }

    private fun buy(
        product: ShopConfig, day: String, purchased: Int, quotedDay: String = day,
        catalog: Map<Int, ShopConfig> = shopId2ShopConfigMap,
    ): ErrorCode {
        val request = ShopBuyReq.newBuilder().setShopId(product.shopId).setDay(quotedDay)
            .setPriceFen(product.priceFen).setBeans(product.beans).setPurchased(purchased).build()
        return ShopManager.handleShopBuy(playerActorState, request, day, catalog)
    }

    private fun product(shopId: Int, price: Int, beans: Long, limit: Int): ShopConfig {
        val json = """{"shopId":$shopId,"name":"礼物","priceFen":$price,"beans":$beans,"dailyLimit":$limit,"iconKey":"bowl","sortOrder":1,"rewardItemId":0,"rewardItemCount":0}"""
        return ShopConfig(JsonParser.parseString(json).asJsonObject)
    }
}
