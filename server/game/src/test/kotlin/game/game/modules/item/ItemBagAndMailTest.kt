package game.game.modules.item

import com.google.gson.JsonParser
import game.common.db.DbPlayer
import game.common.db.model.slg.SlgBuildingData
import game.common.modules.item.config.ItemConfigModule
import game.common.service.SingletonFactory
import game.common.service.registry.ServiceRegistry
import game.common.xls.Tables
import game.game.modules.item.manager.ItemInventoryManager
import game.game.modules.item.manager.ItemUseManager
import game.game.modules.mail.manager.MailClaimManager
import game.game.modules.player.actor.PlayerActorState
import game.proto.ErrorCode
import game.proto.ItemUseReq
import game.proto.MailClaimResp
import game.proto.MailRewardItem
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ItemBagAndMailTest {
    @BeforeTest
    fun setUp() {
        val components = ServiceRegistry.scan("game.common", "game.game")
        SingletonFactory.register(components)
        val tables = Tables { tableName ->
            val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("config/json/$tableName.json"))
            stream.bufferedReader().use { reader ->
                JsonParser.parseReader(reader)
            }
        }
        ItemConfigModule.loadConfig(tables)
    }

    @AfterTest
    fun tearDown() {
        SingletonFactory.clear()
    }

    @Test
    fun unifiedItemsStoreBeansBulletsAndConsumables() = runBlocking {
        val playerActorState = PlayerActorState(
            dbPlayer = DbPlayer(
                _id = 1001L,
                accountId = "debug_bag_tester",
                sectorId = 1,
                nickname = "背包测试员",
                items = mapOf(
                    ItemConfigModule.ITEM_BEANS to 1000L,
                    10001 to 2L,
                    10004 to 1L,
                    20001 to 1L,
                    30001 to 2L,
                    40001 to 1L,
                ),
            ),
            sessionId = 1L,
        )

        // 货币与收藏品不可手动使用
        val beansUseResp = ItemUseManager.handleUseItem(
            playerActorState,
            ItemUseReq.newBuilder().setItemId(ItemConfigModule.ITEM_BEANS).setCount(1).build(),
            syncRemote = false,
        )
        assertEquals(ErrorCode.ItemNotUsable, beansUseResp.code)

        val badgeUseResp = ItemUseManager.handleUseItem(
            playerActorState,
            ItemUseReq.newBuilder().setItemId(40001).setCount(1).build(),
            syncRemote = false,
        )
        assertEquals(ErrorCode.ItemNotUsable, badgeUseResp.code)

        // 开 2 个小型豆子袋 -> +100 欢乐豆
        val pouchResp = ItemUseManager.handleUseItem(
            playerActorState,
            ItemUseReq.newBuilder().setItemId(10001).setCount(2).build(),
            syncRemote = false,
        )
        assertEquals(ErrorCode.ErrOk, pouchResp.code)
        assertEquals(100L, pouchResp.gainedBeans)
        assertEquals(0L, pouchResp.remainCount)
        assertEquals(1100L, playerActorState.dbPlayer.beans)
        assertEquals(0L, ItemInventoryManager.getItemCount(playerActorState, 10001))

        // 开捕鱼基础弹药箱 -> +200 捕鱼子弹（存入统一 items[2]）
        val ammoResp = ItemUseManager.handleUseItem(
            playerActorState,
            ItemUseReq.newBuilder().setItemId(20001).setCount(1).build(),
            syncRemote = false,
        )
        assertEquals(ErrorCode.ErrOk, ammoResp.code)
        assertEquals(200L, ammoResp.gainedFishBullets)
        assertEquals(200L, playerActorState.dbPlayer.fishBullets)
        assertEquals(200L, playerActorState.dbPlayer.items[ItemConfigModule.ITEM_FISH_BULLETS])

        // 开黄金荣耀宝箱 -> +500 豆子 + 附赠 1 张球球开局质量券 (30001)
        val goldResp = ItemUseManager.handleUseItem(
            playerActorState,
            ItemUseReq.newBuilder().setItemId(10004).setCount(1).build(),
            Random(42),
            syncRemote = false,
        )
        assertEquals(ErrorCode.ErrOk, goldResp.code)
        assertEquals(500L, goldResp.gainedBeans)
        assertEquals(1600L, playerActorState.dbPlayer.beans)
        assertEquals(3L, ItemInventoryManager.getItemCount(playerActorState, 30001))

        // 激活球球开局质量加成券（不可重复叠加）
        val boostResp1 = ItemUseManager.handleUseItem(
            playerActorState,
            ItemUseReq.newBuilder().setItemId(30001).setCount(1).build(),
            syncRemote = false,
        )
        assertEquals(ErrorCode.ErrOk, boostResp1.code)
        assertEquals(40, boostResp1.activeBallBoostMass)
        assertEquals(40, playerActorState.dbPlayer.pendingBallBoostMass)
        assertEquals(2L, ItemInventoryManager.getItemCount(playerActorState, 30001))

        val boostResp2 = ItemUseManager.handleUseItem(
            playerActorState,
            ItemUseReq.newBuilder().setItemId(30001).setCount(1).build(),
            syncRemote = false,
        )
        assertEquals(ErrorCode.ItemBallBoostAlreadyActive, boostResp2.code)
        assertEquals(2L, ItemInventoryManager.getItemCount(playerActorState, 30001))

        // 在背包直接手动使用 8 小时和平护盾（50101）-> 应扣除 1 个并开启 8h 护盾
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(
                initialized = true,
                buildings = mapOf(1 to SlgBuildingData(buildingType = 1, level = 1)),
            ),
        )
        ItemInventoryManager.addItems(playerActorState, mapOf(50101 to 3L), pushClient = false)
        val shieldResp = ItemUseManager.handleUseItem(
            playerActorState,
            ItemUseReq.newBuilder().setItemId(50101).setCount(1).build(),
            syncRemote = false,
        )
        assertEquals(ErrorCode.ErrOk, shieldResp.code)
        assertEquals(2L, shieldResp.remainCount)
        assertTrue(playerActorState.dbPlayer.slgData.shieldEndTimeMs > System.currentTimeMillis() + 7 * 3600 * 1000L)
    }

    @Test
    fun mailClaimIdempotentlyCreditsUnifiedItemsOnce() {
        val playerActorState = PlayerActorState(
            dbPlayer = DbPlayer(
                _id = 1002L,
                accountId = "debug_mail_tester",
                sectorId = 1,
                nickname = "邮件测试员",
                items = DbPlayer.defaultItems(500L),
            ),
            sessionId = 2L,
        )

        val claimResp = MailClaimResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .addClaimedMailIds(90001L)
            .addRewards(MailRewardItem.newBuilder().setItemId(ItemConfigModule.ITEM_BEANS).setCount(250L))
            .addRewards(MailRewardItem.newBuilder().setItemId(ItemConfigModule.ITEM_FISH_BULLETS).setCount(150L))
            .addRewards(MailRewardItem.newBuilder().setItemId(10002).setCount(2L))
            .build()

        // 首次入账成功
        assertTrue(MailClaimManager.applyClaimedRewardsIdempotently(playerActorState, claimResp, pushClient = false))
        assertEquals(750L, playerActorState.dbPlayer.beans)
        assertEquals(150L, playerActorState.dbPlayer.fishBullets)
        assertEquals(2L, ItemInventoryManager.getItemCount(playerActorState, 10002))

        // 相同 mailId 重放被幂等拦截，资产不重复增加
        assertFalse(MailClaimManager.applyClaimedRewardsIdempotently(playerActorState, claimResp, pushClient = false))
        assertEquals(750L, playerActorState.dbPlayer.beans)
        assertEquals(150L, playerActorState.dbPlayer.fishBullets)
        assertEquals(2L, ItemInventoryManager.getItemCount(playerActorState, 10002))
    }
}
