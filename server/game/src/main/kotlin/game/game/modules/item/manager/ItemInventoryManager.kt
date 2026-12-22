package game.game.modules.item.manager

import game.common.modules.item.config.ItemConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.proto.ItemEntry
import game.proto.ItemListPush
import game.proto.ItemListResp
import game.proto.ItemUpdatePush

/*
 功能：玩家道具背包库存串行读写与增量推送管理器（仅在 PlayerActor 邮箱内调用）。
 */
object ItemInventoryManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：查询玩家当前持有的指定道具数量。
     */
    fun getItemCount(player: Player, itemId: Int): Long {
        return player.dbPlayer.items[itemId] ?: 0L
    }

    /*
     功能：校验玩家是否持有足够数量的指定道具集合。
     */
    fun checkItems(player: Player, itemId2CountMap: Map<Int, Long>): Boolean {
        val currentItemMap = player.dbPlayer.items
        for ((itemId, requiredCount) in itemId2CountMap) {
            if (requiredCount <= 0L) {
                continue
            }
            val ownedCount = currentItemMap[itemId] ?: 0L
            if (ownedCount < requiredCount) {
                return false
            }
        }
        return true
    }

    /*
     功能：向玩家背包串行增加道具并推送增量 ItemUpdatePush。
     */
    fun addItems(
        player: Player,
        itemId2CountMap: Map<Int, Long>,
        pushClient: Boolean = true,
    ): List<ItemEntry> {
        // 1. 空入参直接短路返回
        if (itemId2CountMap.isEmpty()) {
            return emptyList()
        }
        // 2. 按道具配置堆叠上限逐项累加库存并记录变更条目
        val mutableItems = player.dbPlayer.items.toMutableMap()
        val changedEntryList = ArrayList<ItemEntry>(itemId2CountMap.size)
        for ((itemId, addCount) in itemId2CountMap) {
            if (addCount <= 0L) {
                continue
            }
            val itemConfig = ItemConfigModule.getItemConfig(itemId) ?: continue
            val currentCount = mutableItems[itemId] ?: 0L
            val maxStack = if (itemId == ItemConfigModule.ITEM_BEANS || itemId == ItemConfigModule.ITEM_FISH_BULLETS) {
                Long.MAX_VALUE
            } else {
                itemConfig.maxStack.coerceAtMost(ItemConfigModule.MAX_ITEM_STACK)
            }
            val newCount = if (currentCount > maxStack - addCount) {
                maxStack
            } else {
                currentCount + addCount
            }
            mutableItems[itemId] = newCount
            changedEntryList.add(
                ItemEntry.newBuilder()
                    .setItemId(itemId)
                    .setCount(newCount)
                    .build(),
            )
        }
        // 3. 有实际库存变动时写回玩家主档并按需推送增量更新
        if (changedEntryList.isEmpty()) {
            return emptyList()
        }
        player.dbPlayer = player.dbPlayer.copy(items = mutableItems)
        if (pushClient) {
            pushItemUpdate(player, changedEntryList)
        }
        return changedEntryList
    }

    /*
     功能：从玩家背包串行扣除道具（数量归零自动移除键）并推送增量 ItemUpdatePush。
     */
    fun costItems(
        player: Player,
        itemId2CountMap: Map<Int, Long>,
        pushClient: Boolean = true,
    ): Boolean {
        // 1. 前置校验全部待扣道具库存是否充足
        if (!checkItems(player, itemId2CountMap)) {
            return false
        }
        // 2. 逐项扣减库存（数量归零自动移除键）并收集变更条目
        val mutableItems = player.dbPlayer.items.toMutableMap()
        val changedEntryList = ArrayList<ItemEntry>(itemId2CountMap.size)
        for ((itemId, costCount) in itemId2CountMap) {
            if (costCount <= 0L) {
                continue
            }
            val currentCount = mutableItems[itemId] ?: 0L
            val newCount = (currentCount - costCount).coerceAtLeast(0L)
            if (newCount == 0L) {
                mutableItems.remove(itemId)
            } else {
                mutableItems[itemId] = newCount
            }
            changedEntryList.add(
                ItemEntry.newBuilder()
                    .setItemId(itemId)
                    .setCount(newCount)
                    .build(),
            )
        }
        // 3. 写回玩家主档并按需推送背包增量更新
        if (changedEntryList.isNotEmpty()) {
            player.dbPlayer = player.dbPlayer.copy(items = mutableItems)
            if (pushClient) {
                pushItemUpdate(player, changedEntryList)
            }
        }
        return true
    }

    /*
     功能：构建并返回玩家背包全量 ItemListResp。
     */
    fun buildItemListResp(player: Player): ItemListResp {
        // 1. 初始化全量背包响应并写入当前待生效的球球质量加成
        val itemListRespBuilder = ItemListResp.newBuilder()
            .setPendingBallBoostMass(player.dbPlayer.pendingBallBoostMass)
        // 2. 按道具 ID 升序过滤并填充全部正库存道具条目
        for ((itemId, count) in player.dbPlayer.items.entries.sortedBy { entry -> entry.key }) {
            if (count > 0L) {
                itemListRespBuilder.addItems(
                    ItemEntry.newBuilder()
                        .setItemId(itemId)
                        .setCount(count)
                        .build(),
                )
            }
        }
        return itemListRespBuilder.build()
    }

    /*
     功能：登录时向客户端推送全量背包数据 ItemListPush。
     */
    fun pushFullItemList(player: Player) {
        // 1. 按道具 ID 升序构建全量背包推送消息
        val itemListPushBuilder = ItemListPush.newBuilder()
            .setPendingBallBoostMass(player.dbPlayer.pendingBallBoostMass)
        for ((itemId, count) in player.dbPlayer.items.entries.sortedBy { entry -> entry.key }) {
            if (count > 0L) {
                itemListPushBuilder.addItems(
                    ItemEntry.newBuilder()
                        .setItemId(itemId)
                        .setCount(count)
                        .build(),
                )
            }
        }
        // 2. 向客户端推送全量背包数据
        playerService.postToClient(player, itemListPushBuilder.build())
    }

    /*
     功能：向客户端推送背包增量更新 ItemUpdatePush。
     */
    fun pushItemUpdate(player: Player, changedEntries: List<ItemEntry>) {
        val itemUpdatePush = ItemUpdatePush.newBuilder()
            .addAllChangedItems(changedEntries)
            .setPendingBallBoostMass(player.dbPlayer.pendingBallBoostMass)
            .build()
        playerService.postToClient(player, itemUpdatePush)
    }
}
