package game.game.modules.shop

import game.common.modules.event.EventService
import game.common.modules.shop.config.ShopConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.item.ItemService
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.rank.RankService
import game.game.modules.shop.manager.ShopManager
import game.game.modules.shop.manager.ShopProtoManager
import game.proto.ErrorCode
import game.proto.ShopBuyReq

/*
 功能：商城领域入口服务，处理玩家货架同步、商品列表查询及购买发奖与资产同步。
 */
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
    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    override fun onInit() {
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)
    }

    private fun onPlayerSyncModuleData(syncEvent: PlayerSyncModuleDataEventData) {
        val playerActorState = syncEvent.playerActorState
        val playerShopShelf = shopProtoManager.toPlayerShopShelf(
            playerActorState.dbPlayer, syncEvent.day.toString(), ShopConfigModule.shopId2ShopConfigMap.values,
        )
        val shopShelfPush = shopProtoManager.toShopShelfPush(playerShopShelf)
        playerService.postToClient(playerActorState, shopShelfPush)
    }

    /*
     功能：构建当前营业日的商城货架列表并返回给玩家。
     */
    fun handleShopList(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val playerShopShelf = shopProtoManager.toPlayerShopShelf(
            playerActorState.dbPlayer, GameClock.today().toString(), ShopConfigModule.shopId2ShopConfigMap.values,
        )
        val shopListResponse = shopProtoManager.toShopListResponse(playerShopShelf)
        playerService.postToClient(playerActorState, shopListResponse)
    }

    /*
     功能：处理玩家商城购买请求，发放对应奖励物品并同步资产、货架与排行榜。
     */
    suspend fun handleShopBuy(playerActor: PlayerActor, shopBuyRequest: ShopBuyReq) {
        // 1. 采样当前营业日与商品配置并执行限购校验与欢乐豆发放
        val playerActorState = playerActor.state
        val businessDay = GameClock.today().toString()
        val shopId2ShopConfigMap = ShopConfigModule.shopId2ShopConfigMap
        val beansBeforePurchase = playerActorState.dbPlayer.beans
        val purchaseCode = shopManager.handleShopBuy(playerActorState, shopBuyRequest, businessDay, shopId2ShopConfigMap)
        // 2. 若购买成功且商品附带道具奖励，则发放对应物品至背包
        val shopConfig = shopId2ShopConfigMap[shopBuyRequest.shopId]
        var addedItemId = 0
        var addedItemCount = 0L
        if (purchaseCode == ErrorCode.ErrOk && shopConfig != null && shopConfig.rewardItemId > 0 && shopConfig.rewardItemCount > 0L) {
            itemService.addItems(playerActorState, mapOf(shopConfig.rewardItemId to shopConfig.rewardItemCount))
            addedItemId = shopConfig.rewardItemId
            addedItemCount = shopConfig.rewardItemCount
        }
        // 3. 组装最新货架与购买结果响应，并同步玩家资产、Center 摘要及排行榜
        val playerShopShelf = shopProtoManager.toPlayerShopShelf(playerActorState.dbPlayer, businessDay, shopId2ShopConfigMap.values)
        val shopBuyResponse = shopProtoManager.toShopBuyResponse(
            purchaseCode,
            playerActorState.dbPlayer.beans - beansBeforePurchase,
            playerShopShelf,
            addedItemId,
            addedItemCount,
        )
        if (shopBuyResponse.code == ErrorCode.ErrOk) {
            playerService.postPlayerInfoSync(playerActorState)
            playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        }
        playerService.postToClient(playerActorState, shopBuyResponse)
        if (shopBuyResponse.code == ErrorCode.ErrOk) {
            rankService.syncPlayerRank(playerActorState.dbPlayer)
        }
    }
}
