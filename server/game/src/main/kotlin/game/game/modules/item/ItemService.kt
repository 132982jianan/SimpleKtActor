package game.game.modules.item

import game.common.modules.event.EventService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.item.manager.ItemInventoryManager
import game.game.modules.item.manager.ItemUseManager
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
import game.proto.ItemEntry
import game.proto.ItemUseReq
import kotlin.random.Random

/*
 功能：通用道具背包领域唯一对外入口，供客户端协议、邮件领奖、商城购买与球球加成券统一调用。
 */
object ItemService : IService {
    private val itemInventoryManager: ItemInventoryManager
        get() = SingletonFactory.getInst(ItemInventoryManager::class.java)

    private val itemUseManager: ItemUseManager
        get() = SingletonFactory.getInst(ItemUseManager::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    override fun onInit() {
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)
    }

    private fun onPlayerSyncModuleData(playerSyncModuleDataEventData: PlayerSyncModuleDataEventData) {
        if (playerSyncModuleDataEventData.login) {
            itemInventoryManager.pushFullItemList(playerSyncModuleDataEventData.playerActorState)
        }
    }

    /*
     功能：查询玩家持有的指定道具数量。
     */
    fun getItemCount(playerActorState: PlayerActorState, itemId: Int): Long {
        return itemInventoryManager.getItemCount(playerActorState, itemId)
    }

    /*
     功能：校验玩家背包是否满足指定道具集合需求。
     */
    fun checkItems(playerActorState: PlayerActorState, itemId2CountMap: Map<Int, Long>): Boolean {
        return itemInventoryManager.checkItems(playerActorState, itemId2CountMap)
    }

    /*
     功能：向玩家背包串行发放道具并推送增量更新。
     */
    fun addItems(
        playerActorState: PlayerActorState,
        itemId2CountMap: Map<Int, Long>,
        pushClient: Boolean = true,
    ): List<ItemEntry> {
        return itemInventoryManager.addItems(playerActorState, itemId2CountMap, pushClient)
    }

    /*
     功能：从玩家背包串行扣除指定道具并推送增量更新。
     */
    fun costItems(playerActorState: PlayerActorState, itemId2CountMap: Map<Int, Long>): Boolean {
        return itemInventoryManager.costItems(playerActorState, itemId2CountMap)
    }

    /*
     功能：处理客户端查询背包列表请求，下发 ItemListResp。
     */
    fun handleItemList(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val itemListResp = itemInventoryManager.buildItemListResp(playerActorState)
        playerService.postToClient(playerActorState, itemListResp)
    }

    /*
     功能：处理客户端使用道具请求，执行道具效果并下发 ItemUseResp。
     */
    suspend fun handleItemUse(playerActor: PlayerActor, itemUseReq: ItemUseReq, random: Random = Random.Default) {
        val playerActorState = playerActor.state
        val itemUseResp = itemUseManager.handleUseItem(playerActorState, itemUseReq, random)
        playerService.postToClient(playerActorState, itemUseResp)
    }

    /*
     功能：恢复玩家已激活的球球开局质量加成（用于取消匹配或异常停服回滚）。
     */
    fun restorePendingBallBoost(playerActorState: PlayerActorState, boostMass: Int) {
        if (boostMass <= 0) {
            return
        }
        val nextBoostMass = maxOf(playerActorState.dbPlayer.pendingBallBoostMass, boostMass)
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(pendingBallBoostMass = nextBoostMass)
        itemInventoryManager.pushItemUpdate(playerActorState, emptyList())
    }
}
