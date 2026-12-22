package game.room.modules.ball

import com.google.gson.JsonParser
import game.common.actor.ActorGroup
import game.common.actor.ActorRegistry
import game.common.modules.ball.config.BallConfigModule
import game.common.service.SingletonFactory
import game.common.service.registry.ServiceRegistry
import game.common.xls.Tables
import game.proto.BallEntityType
import game.proto.ErrorCode
import game.proto.PlayerBrief
import game.room.modules.ball.actor.BallRoomActor
import game.room.modules.ball.actor.BallRoomActorId
import game.room.modules.ball.actor.BallRoomActorState
import game.room.modules.ball.manager.BallAoiGridManager
import game.room.modules.ball.manager.BallBotAiManager
import game.room.modules.ball.manager.BallPhysicsManager
import game.room.modules.ball.manager.BallRoomLifecycleManager
import game.room.modules.ball.model.BallAoiGrid
import game.room.modules.ball.model.BallCellEntity
import game.room.modules.ball.model.BallPlayerEntity
import game.room.modules.ball.model.BallStaticEntity
import game.rpc.proto.BallRoomCreateAsk
import game.rpc.proto.BallRoomParticipant
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BallRoomEngineTest {
    @BeforeTest
    fun setUp() {
        val components = ServiceRegistry.scan("game.common", "game.room")
        SingletonFactory.register(components)
        val tables = Tables { tableName ->
            val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("config/json/$tableName.json"))
            stream.bufferedReader().use { reader ->
                JsonParser.parseReader(reader)
            }
        }
        BallConfigModule.loadConfig(tables)
    }

    @AfterTest
    fun tearDown() {
        SingletonFactory.clear()
    }

    private fun createEmptyState(mapSize: Int = 4000): BallRoomActorState {
        val now = 1_700_000_000_000L
        return BallRoomActorState(
            roomId = 8801L,
            tierId = 2,
            tierName = "进阶赏金场",
            mapSize = mapSize,
            roundDurationSec = 180,
            targetFoodCount = 100,
            targetVirusCount = 10,
            startPhysicalMs = now,
            endPhysicalMs = now + 180_000L,
            aoiGrid = BallAoiGrid(mapSize),
        )
    }

    @Test
    fun aoiGridMultiCellUnionFindsEntitiesAcrossBothCells() {
        val state = createEmptyState(4000)
        val player = BallPlayerEntity(
            playerId = 10L,
            nickname = "双球视野",
            colorIndex = 1,
            isBot = false,
            aiPersonality = 0,
            online = true,
            aiTakeover = false,
            gameNodeId = null,
        )
        state.playerId2EntityMap[10L] = player

        val cellA = BallCellEntity(1L, 10L, "双球视野", 1, false, x = 500f, y = 500f, massFloat = 60f)
        val cellB = BallCellEntity(2L, 10L, "双球视野", 1, false, x = 2500f, y = 500f, massFloat = 60f)
        BallAoiGridManager.addCell(state, cellA)
        BallAoiGridManager.addCell(state, cellB)

        val nearFoodA = BallStaticEntity(100L, BallEntityType.BallEntityFood, x = 540f, y = 520f, mass = 2, radius = 8f)
        val nearFoodB = BallStaticEntity(101L, BallEntityType.BallEntityFood, x = 2540f, y = 510f, mass = 2, radius = 8f)
        val farFood = BallStaticEntity(102L, BallEntityType.BallEntityFood, x = 3900f, y = 3900f, mass = 2, radius = 8f)
        BallAoiGridManager.addStatic(state, nearFoodA)
        BallAoiGridManager.addStatic(state, nearFoodB)
        BallAoiGridManager.addStatic(state, farFood)

        val visible = BallAoiGridManager.queryPlayerVisibleEntities(state, player)
        assertTrue(100L in visible)
        assertTrue(101L in visible)
        assertFalse(102L in visible)
    }

    @Test
    fun splitEnforcesMassLimitCooldownAndMergesAfterCooldown() {
        val state = createEmptyState(4000)
        val now = 1_700_000_000_000L
        val player = BallPlayerEntity(11L, "分身大师", 2, false, 0, true, false, null, dirX = 1f, dirY = 0f, speedRatio = 1f)
        state.playerId2EntityMap[11L] = player

        // 质量 30 不足 36，无法分裂
        val smallCell = BallCellEntity(state.allocateEntityId(), 11L, "分身大师", 2, false, x = 1000f, y = 1000f, massFloat = 30f)
        BallAoiGridManager.addCell(state, smallCell)
        assertEquals(ErrorCode.BallSplitMassNotEnough, BallPhysicsManager.handleSplit(state, player, now).first)

        // 提升质量至 120 后分裂成功 -> 2 球各 60 质量
        smallCell.massFloat = 120f
        smallCell.refreshRadius()
        val (splitCode, newCount) = BallPhysicsManager.handleSplit(state, player, now)
        assertEquals(ErrorCode.ErrOk, splitCode)
        assertEquals(2, newCount)

        // 冷却期内拒绝再次分裂
        assertEquals(ErrorCode.BallSplitCooldown, BallPhysicsManager.handleSplit(state, player, now + 100L).first)

        // 将两球靠近并推过合体冷却期后应自动融合为 1 球
        val cells = player.cellIdSet.map { state.entityId2CellMap.getValue(it) }
        cells[0].x = 1200f
        cells[0].y = 1200f
        cells[1].x = 1210f
        cells[1].y = 1200f
        val afterMergeTime = cells[0].mergeAtMs + 1000L
        BallPhysicsManager.stepPhysicsTick(state, 0.05f, afterMergeTime, { _, _ -> }, Random(1))
        assertEquals(1, player.cellIdSet.size)
        assertTrue(BallPhysicsManager.computePlayerTotalMass(state, player) >= 118)
    }

    @Test
    fun virusBurstsBigCellAndFeedingSevenSporesSplitsVirus() {
        val state = createEmptyState(4000)
        val now = 1_700_000_000_000L
        val player = BallPlayerEntity(12L, "推刺高手", 3, false, 0, true, false, null, dirX = 1f, dirY = 0f, speedRatio = 0f)
        state.playerId2EntityMap[12L] = player

        val virus = BallStaticEntity(
            entityId = state.allocateEntityId(),
            type = BallEntityType.BallEntityVirus,
            x = 1500f,
            y = 1500f,
            mass = BallPhysicsManager.VIRUS_MASS,
            radius = BallPhysicsManager.VIRUS_RADIUS,
        )
        BallAoiGridManager.addStatic(state, virus)

        // 连续喂 7 颗孢子 -> 刺球分裂射出第 2 颗绿刺
        for (i in 1..7) {
            val spore = BallStaticEntity(
                entityId = state.allocateEntityId(),
                type = BallEntityType.BallEntitySpore,
                ownerId = 12L,
                x = 1490f,
                y = 1500f,
                vx = 300f,
                vy = 0f,
                stopAtMs = now + 300L,
                mass = BallPhysicsManager.SPORE_MASS,
                radius = BallPhysicsManager.SPORE_RADIUS,
            )
            BallAoiGridManager.addStatic(state, spore)
            BallPhysicsManager.stepPhysicsTick(state, 0.05f, now + i * 50L, { _, _ -> }, Random(2))
        }
        val virusCountAfterFeed = state.entityId2StaticMap.values.count { it.type == BallEntityType.BallEntityVirus }
        assertEquals(2, virusCountAfterFeed)

        // 200 质量大球覆盖原绿刺 -> 炸裂为多颗小球且获得 +60 质量
        val bigCell = BallCellEntity(
            entityId = state.allocateEntityId(),
            ownerId = 12L,
            ownerName = "推刺高手",
            colorIndex = 3,
            isBot = false,
            x = virus.x,
            y = virus.y,
            massFloat = 200f,
        )
        BallAoiGridManager.addCell(state, bigCell)
        BallPhysicsManager.stepPhysicsTick(state, 0.05f, now + 1000L, { _, _ -> }, Random(3))
        assertTrue(player.cellIdSet.size >= 4)
        assertTrue(BallPhysicsManager.computePlayerTotalMass(state, player) >= 255)
    }

    @Test
    fun bigCellEatsSmallEnemyAndTriggersRespawnCountdown() {
        val state = createEmptyState(4000)
        val now = 1_700_000_000_000L

        val hunter = BallPlayerEntity(21L, "猎手", 1, false, 0, true, false, null)
        val prey = BallPlayerEntity(22L, "猎物", 2, false, 0, true, false, null)
        state.playerId2EntityMap[21L] = hunter
        state.playerId2EntityMap[22L] = prey

        val big = BallCellEntity(state.allocateEntityId(), 21L, "猎手", 1, false, x = 2000f, y = 2000f, massFloat = 100f)
        val small = BallCellEntity(state.allocateEntityId(), 22L, "猎物", 2, false, x = 2005f, y = 2000f, massFloat = 30f)
        BallAoiGridManager.addCell(state, big)
        BallAoiGridManager.addCell(state, small)

        var wipedKiller = ""
        BallPhysicsManager.stepPhysicsTick(
            state = state,
            deltaSeconds = 0.05f,
            nowMs = now,
            onPlayerWiped = { victim, killerName ->
                if (victim.playerId == 22L) {
                    wipedKiller = killerName
                }
            },
            random = Random(4),
        )
        assertEquals("猎手", wipedKiller)
        assertTrue(prey.isDead)
        assertEquals(1, hunter.killCount)
        assertEquals(130, big.mass)
    }

    @Test
    fun fiftyPlayerRoomRunsTwentyTicksFast() {
        val actorGroup = ActorGroup(ActorRegistry<BallRoomActorId, BallRoomActorState>())
        val actor = BallRoomActor(BallRoomActorId(9901L), actorGroup)
        val createAsk = BallRoomCreateAsk.newBuilder()
            .setRoomId(9901L)
            .setTierId(3)
        for (i in 1..10) {
            createAsk.addParticipants(
                BallRoomParticipant.newBuilder()
                    .setBrief(PlayerBrief.newBuilder().setPlayerId(i.toLong()).setNickname("玩家$i"))
                    .setGameNodeId(1)
                    .setBoostMass(if (i == 1) 40 else 0)
                    .setEntryBeans(200L)
                    .build(),
            )
        }
        val answer = BallRoomLifecycleManager.handleCreateRoom(actor, createAsk.build(), startTickLoop = false, random = Random(99))
        assertTrue(answer.ok)
        assertEquals(50, actor.state.playerId2EntityMap.size)
        // 玩家 1 使用了加成券 -> 首命质量 20 + 40 = 60
        assertEquals(60, BallPhysicsManager.computePlayerTotalMass(actor.state, actor.state.playerId2EntityMap.getValue(1L)))

        val startNs = System.nanoTime()
        val baseMs = System.currentTimeMillis()
        for (tick in 1..20) {
            actor.state.tickSeq = tick.toLong()
            BallBotAiManager.stepAiShard(actor.state, baseMs + tick * 50L, Random(tick))
            BallPhysicsManager.stepPhysicsTick(actor.state, 0.05f, baseMs + tick * 50L, { _, _ -> }, Random(tick))
            BallPhysicsManager.replenishFoods(actor.state, Random(tick))
        }
        val avgTickMs = (System.nanoTime() - startNs) / 1_000_000.0 / 20.0
        assertTrue(avgTickMs < 25.0, "单 50ms 物理拍平均耗时异常过高: ${avgTickMs}ms")
    }
}
