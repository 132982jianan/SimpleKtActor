package game.game.modules.item.manager

import game.common.modules.item.config.ItemConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.xls.EItemType
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActorState
import game.game.modules.rank.RankService
import game.game.modules.slg.SlgService
import game.proto.ErrorCode
import game.proto.ItemEntry
import game.proto.ItemUseReq
import game.proto.ItemUseResp
import kotlin.random.Random

/*
 功能：道具消耗使用效果执行器（开启豆子宝箱、补充捕鱼弹药、激活球球质量加成券与综合宝箱）。
 */
object ItemUseManager : IService {
    private val itemInventoryManager: ItemInventoryManager
        get() = SingletonFactory.getInst(ItemInventoryManager::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    /*
     功能：在 PlayerActor 邮箱内串行校验并执行道具使用逻辑，返回结果响应。
     */
    suspend fun handleUseItem(
        playerActorState: PlayerActorState,
        itemUseReq: ItemUseReq,
        random: Random = Random.Default,
        syncRemote: Boolean = true,
    ): ItemUseResp {
        // 1. 校验道具配置、可使用性、数量合法性、库存及特殊道具前置条件
        val itemId = itemUseReq.itemId
        val useCount = itemUseReq.count
        val itemConfig = ItemConfigModule.getItemConfig(itemId)
            ?: return failResp(itemId, ErrorCode.ItemNotFound, playerActorState)
        if (!itemConfig.usable || itemConfig.itemType == EItemType.collectible || itemConfig.itemType == EItemType.currency) {
            return failResp(itemId, ErrorCode.ItemNotUsable, playerActorState)
        }
        if (useCount <= 0L || useCount > 10_000L) {
            return failResp(itemId, ErrorCode.ErrInvalidParam, playerActorState)
        }
        val ownedCount = itemInventoryManager.getItemCount(playerActorState, itemId)
        if (ownedCount < useCount) {
            return failResp(itemId, ErrorCode.ItemNotEnough, playerActorState)
        }

        if (itemConfig.itemType == EItemType.ball_mass_boost) {
            if (useCount != 1L) {
                return failResp(itemId, ErrorCode.ErrInvalidParam, playerActorState)
            }
            if (playerActorState.dbPlayer.pendingBallBoostMass > 0) {
                return failResp(itemId, ErrorCode.ItemBallBoostAlreadyActive, playerActorState)
            }
        }

        // 2. 先扣除被使用道具，再按道具类型执行对应效果（开箱/加弹/加成/SLG 道具）
        if (!itemInventoryManager.costItems(playerActorState, mapOf(itemId to useCount), pushClient = syncRemote)) {
            return failResp(itemId, ErrorCode.ItemNotEnough, playerActorState)
        }

        var gainedBeans = 0L
        var gainedFishBullets = 0L
        val gainedSubItems = ArrayList<ItemEntry>()

        when (itemConfig.itemType) {
            EItemType.bean_chest -> {
                val minBeans = itemConfig.effectParam1
                val maxBeans = itemConfig.effectParam2.coerceAtLeast(minBeans)
                var totalBeans = 0L
                for (index in 0L until useCount) {
                    val rolledBeans = if (minBeans == maxBeans) {
                        minBeans
                    } else {
                        random.nextLong(minBeans, maxBeans + 1L)
                    }
                    totalBeans += rolledBeans
                }
                gainedBeans = totalBeans
                itemInventoryManager.addItems(playerActorState, mapOf(ItemConfigModule.ITEM_BEANS to gainedBeans), pushClient = syncRemote)
            }
            EItemType.fish_bullet_pack -> {
                gainedFishBullets = itemConfig.effectParam1 * useCount
                itemInventoryManager.addItems(playerActorState, mapOf(ItemConfigModule.ITEM_FISH_BULLETS to gainedFishBullets), pushClient = syncRemote)
            }
            EItemType.ball_mass_boost -> {
                val boostMass = itemConfig.effectParam1.toInt()
                playerActorState.dbPlayer = playerActorState.dbPlayer.copy(pendingBallBoostMass = boostMass)
                if (syncRemote) {
                    itemInventoryManager.pushItemUpdate(playerActorState, emptyList())
                }
            }
            EItemType.composite_chest -> {
                gainedBeans = itemConfig.effectParam1 * useCount
                val rewardMap = linkedMapOf<Int, Long>()
                if (gainedBeans > 0L) {
                    rewardMap[ItemConfigModule.ITEM_BEANS] = gainedBeans
                }
                if (itemConfig.bonusItemId > 0 && itemConfig.bonusItemCount > 0L) {
                    val totalSubCount = itemConfig.bonusItemCount * useCount
                    rewardMap[itemConfig.bonusItemId] = (rewardMap[itemConfig.bonusItemId] ?: 0L) + totalSubCount
                    gainedSubItems.add(
                        ItemEntry.newBuilder()
                            .setItemId(itemConfig.bonusItemId)
                            .setCount(totalSubCount)
                            .build(),
                    )
                }
                if (rewardMap.isNotEmpty()) {
                    itemInventoryManager.addItems(playerActorState, rewardMap, pushClient = syncRemote)
                }
            }
            EItemType.slg_stamina -> {
                val gainedStamina = (itemConfig.effectParam1 * useCount).toInt()
                slgService.useStaminaPotion(playerActorState, gainedStamina)
            }
            EItemType.slg_shield -> {
                val durationSeconds = itemConfig.effectParam1 * useCount
                slgService.usePeaceShieldItem(playerActorState, durationSeconds, syncRemote = syncRemote)
            }
            else -> {
                itemInventoryManager.addItems(playerActorState, mapOf(itemId to useCount), pushClient = syncRemote)
                return failResp(itemId, ErrorCode.ItemNotUsable, playerActorState)
            }
        }

        // 3. 组装使用结果响应并按需同步客户端资料、Center 摘要与豆子榜
        val remainCount = itemInventoryManager.getItemCount(playerActorState, itemId)
        val itemUseResp = ItemUseResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setItemId(itemId)
            .setRemainCount(remainCount)
            .setGainedBeans(gainedBeans)
            .setGainedFishBullets(gainedFishBullets)
            .setActiveBallBoostMass(playerActorState.dbPlayer.pendingBallBoostMass)
            .addAllGainedItems(gainedSubItems)
            .build()

        if (syncRemote) {
            playerService.postPlayerInfoSync(playerActorState)
            playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
            if (gainedBeans > 0L) {
                rankService.syncPlayerRank(playerActorState.dbPlayer)
            }
        }
        return itemUseResp
    }

    private fun failResp(itemId: Int, errorCode: ErrorCode, playerActorState: PlayerActorState): ItemUseResp {
        return ItemUseResp.newBuilder()
            .setCode(errorCode)
            .setItemId(itemId)
            .setRemainCount(itemInventoryManager.getItemCount(playerActorState, itemId))
            .setActiveBallBoostMass(playerActorState.dbPlayer.pendingBallBoostMass)
            .build()
    }
}
