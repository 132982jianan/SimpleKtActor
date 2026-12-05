package game.game.modules.shop

import game.common.modules.event.EventService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.rank.RankService
import game.common.modules.shop.config.ShopConfigModule
import game.game.modules.shop.manager.ShopManager
import game.proto.ErrorCode
import game.proto.ShopBuyReq
import game.game.modules.shop.manager.ShopProtoManager

object ShopService : IService {
    private val shopProtoManager: ShopProtoManager
        get() = SingletonFactory.getInst(ShopProtoManager::class.java)
    private val shopManager: ShopManager
        get() = SingletonFactory.getInst(ShopManager::class.java)
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)
    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)
    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    override fun onInit() {
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)
    }

    private fun onPlayerSyncModuleData(syncEvent: PlayerSyncModuleDataEventData) {
        val playerShopShelf = shopProtoManager.toPlayerShopShelf(
            syncEvent.player.dbPlayer, syncEvent.day.toString(), ShopConfigModule.shopId2ShopConfigMap.values,
        )
        val shopShelfPush = shopProtoManager.toShopShelfPush(playerShopShelf)
        playerService.postToClient(syncEvent.player, shopShelfPush)
    }

    fun handleShopList(player: Player) {
        val playerShopShelf = shopProtoManager.toPlayerShopShelf(
            player.dbPlayer, GameClock.today().toString(), ShopConfigModule.shopId2ShopConfigMap.values,
        )
        val shopListResponse = shopProtoManager.toShopListResponse(playerShopShelf)
        playerService.postToClient(player, shopListResponse)
    }

    suspend fun handleShopBuy(player: Player, shopBuyRequest: ShopBuyReq) {
        val businessDay = GameClock.today().toString()
        val shopId2ShopConfigMap = ShopConfigModule.shopId2ShopConfigMap
        val beansBeforePurchase = player.dbPlayer.beans
        val purchaseCode = shopManager.handleShopBuy(player, shopBuyRequest, businessDay, shopId2ShopConfigMap)
        val playerShopShelf = shopProtoManager.toPlayerShopShelf(player.dbPlayer, businessDay, shopId2ShopConfigMap.values)
        val shopBuyResponse = shopProtoManager.toShopBuyResponse(purchaseCode, player.dbPlayer.beans - beansBeforePurchase, playerShopShelf)
        if (shopBuyResponse.code == ErrorCode.ErrOk) {
            playerService.postPlayerInfoSync(player)
            playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
        }
        playerService.postToClient(player, shopBuyResponse)
        if (shopBuyResponse.code == ErrorCode.ErrOk) {
            rankService.syncPlayerRank(player.dbPlayer)
        }
    }
}
