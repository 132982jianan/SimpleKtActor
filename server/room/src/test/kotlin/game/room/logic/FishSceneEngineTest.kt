package game.room.logic

import game.room.modules.fish.actor.FishSceneActor
import com.google.gson.JsonParser
import game.common.actor.Actor
import game.common.actor.ActorGroup
import game.common.actor.ActorRegistry
import game.common.modules.fish.config.FishConfigModule
import game.common.nacos.NodeId
import game.common.service.SingletonFactory
import game.common.xls.Tables
import game.proto.ErrorCode
import game.proto.FishFireReq
import game.proto.FishPathType
import game.proto.PlayerBrief
import game.room.modules.fish.manager.FishCombatManager
import game.room.modules.fish.manager.FishPathMathManager
import game.room.modules.fish.manager.FishSceneBroadcastManager
import game.room.modules.fish.manager.FishSceneLifecycleManager
import game.room.modules.fish.manager.FishSceneTickManager
import game.room.modules.fish.manager.FishSpawnerManager
import game.room.modules.fish.model.FishBulletState
import game.room.modules.fish.model.FishEntityState
import game.room.modules.fish.model.FishPoint2D
import game.room.modules.fish.actor.FishSceneActorId
import game.room.modules.fish.actor.FishSceneActorState
import game.room.modules.fish.model.FishSeatState
import game.rpc.proto.FishRoomJoinAsk
import game.rpc.proto.FishRoomPlayerOfflineAsk
import game.rpc.proto.FishRoomSitDownAsk
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FishSceneEngineTest {
    @BeforeTest
    fun setUpSingletonsAndConfig() {
        SingletonFactory.register(
            listOf(
                FishPathMathManager,
                FishSceneBroadcastManager,
                FishSpawnerManager,
                FishCombatManager,
                FishSceneLifecycleManager,
                FishSceneTickManager,
            ),
        )
        val tables = Tables { tableName ->
            val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("config/json/$tableName.json"))
            stream.bufferedReader().use { reader ->
                JsonParser.parseReader(reader)
            }
        }
        FishConfigModule.loadConfig(tables)
    }

    @Test
    fun loadsFishConfigModuleCorrectly() {
        assertEquals(3, FishConfigModule.enabledTierList.size)
        assertEquals(4, FishConfigModule.sortedCannonList.size)
        assertEquals(15, FishConfigModule.allSpeciesList.size)
        assertEquals(4, FishConfigModule.enabledShopList.size)
        assertEquals(30, FishConfigModule.disconnectGraceSec)
        assertEquals(120, FishConfigModule.afkStandUpSec)
        assertEquals(60, FishConfigModule.emptyRoomRecycleSec)
        assertEquals(150, FishConfigModule.tideIntervalSec)
        assertEquals(5000, FishConfigModule.freezeDurationMs)
        assertEquals(5, FishConfigModule.bulletMaxBounces)
        assertEquals(15, FishConfigModule.maxActiveBulletsPerSeat)
        assertEquals(2000, FishConfigModule.rewardSyncIntervalMs)
    }

    @Test
    fun evaluatesAllFourDeterministicPathsAccurately() {
        // 1. Linear midpoint
        val lin = FishPathMathManager.evaluatePathPosition(
            FishPathType.FishPathLinear,
            listOf(FishPoint2D(0.0, 100.0), FishPoint2D(1000.0, 500.0)),
            emptyList(),
            0.5,
        )
        assertEquals(500.0, lin.x, 1e-6)
        assertEquals(300.0, lin.y, 1e-6)

        // 2. Cubic Bezier symmetric midpoint
        val bez = FishPathMathManager.evaluatePathPosition(
            FishPathType.FishPathCubicBezier,
            listOf(
                FishPoint2D(0.0, 0.0),
                FishPoint2D(0.0, 400.0),
                FishPoint2D(400.0, 400.0),
                FishPoint2D(400.0, 0.0),
            ),
            emptyList(),
            0.5,
        )
        assertEquals(200.0, bez.x, 1e-6)
        assertEquals(300.0, bez.y, 1e-6)

        // 3. Sine wave peak at u = 0.25 with freq = 1.0, phase = 0
        val sine = FishPathMathManager.evaluatePathPosition(
            FishPathType.FishPathSineWave,
            listOf(FishPoint2D(0.0, 360.0), FishPoint2D(1000.0, 360.0)),
            listOf(50.0, 1.0, 0.0),
            0.25,
        )
        assertEquals(250.0, sine.x, 1e-6)
        assertEquals(410.0, sine.y, 1e-6)

        // 4. Arc at 90 degrees
        val arc = FishPathMathManager.evaluatePathPosition(
            FishPathType.FishPathArc,
            listOf(FishPoint2D(640.0, 360.0)),
            listOf(200.0, 0.0, PI),
            0.5,
        )
        assertEquals(640.0, arc.x, 1e-6)
        assertEquals(560.0, arc.y, 1e-6)
    }

    @Test
    fun freezePausesMotionTimeAndResumesWithZeroJump() {
        val state = createTestState()
        val fish = createDummyFish(fishId = 1L, speciesId = 101, spawnMotionTimeMs = 0L, durationMs = 10_000)
        state.fishId2FishEntityMap[fish.fishId] = fish

        // 正常推进 1 秒（20 拍）
        repeat(20) { FishSceneTickManager.stepSingleTick(state) }
        assertEquals(1000L, state.sceneTimeMs)
        assertEquals(1000L, state.motionTimeMs)
        val posBeforeFreeze = FishPathMathManager.evaluateFishPosition(fish, state.motionTimeMs)

        // 触发 5 秒冰冻
        state.freezeUntilSceneTimeMs = state.sceneTimeMs + 5000L
        repeat(100) { FishSceneTickManager.stepSingleTick(state) }
        assertEquals(6000L, state.sceneTimeMs)
        assertEquals(1000L, state.motionTimeMs, "冰冻期间 motionTimeMs 必须保持静止")
        val posDuringFreeze = FishPathMathManager.evaluateFishPosition(fish, state.motionTimeMs)
        assertEquals(posBeforeFreeze.x, posDuringFreeze.x, 1e-9)
        assertEquals(posBeforeFreeze.y, posDuringFreeze.y, 1e-9)

        // 解冻后下一拍严格从 1000 -> 1050 连续推进，无位置跳变
        FishSceneTickManager.stepSingleTick(state)
        assertEquals(6050L, state.sceneTimeMs)
        assertEquals(1050L, state.motionTimeMs)
        val posAfterResume = FishPathMathManager.evaluateFishPosition(fish, state.motionTimeMs)
        assertTrue(abs(posAfterResume.x - posBeforeFreeze.x) < 10.0)
    }

    @Test
    fun bulletMultiWallBounceAndSegmentCollisionPreventsTunneling() {
        val bullet = FishBulletState(
            bulletId = 1L,
            ownerPlayerId = 100L,
            seat = 0,
            cannonLevel = 1,
            damage = 1,
            radius = 8.0,
            x = 1275.0,
            y = 100.0,
            vx = 800.0,
            vy = -200.0,
            bouncesLeft = 2,
            spawnSceneTimeMs = 0L,
        )
        val alive1 = FishCombatManager.advanceBulletWithBounce(bullet, 0.05, 50L)
        assertTrue(alive1)
        assertTrue(bullet.vx < 0.0, "撞右侧墙后 X 速度应反向")
        assertEquals(1, bullet.bouncesLeft)

        // 高速线段穿鱼检测：子弹从 (100, 300) 飞到 (500, 300)，鱼在 (300, 310) 半径 20，应精准命中
        val distSq = FishPathMathManager.pointToSegmentDistSq(100.0, 300.0, 500.0, 300.0, 300.0, 310.0)
        assertEquals(100.0, distSq, 1e-6)
        assertTrue(distSq <= 28.0 * 28.0)

        // 超过反弹次数销毁
        bullet.bouncesLeft = 0
        bullet.x = 5.0
        bullet.vx = -800.0
        val alive2 = FishCombatManager.advanceBulletWithBounce(bullet, 0.05, 100L)
        assertFalse(alive2)
    }

    @Test
    fun bossSplitRewardStrictlyConservesIntegerBeans() {
        // Boss 总奖 901 豆：尾刀 40% = floor(901*0.4) = 360，分红池 541 按伤害 10:20:30 分摊
        val rewards = FishCombatManager.computeRewardDistribution(
            totalRewardBeans = 901L,
            rewardMode = FishConfigModule.REWARD_MODE_SPLIT_BOSS,
            killerPlayerId = 1L,
            playerId2DamageMap = linkedMapOf(1L to 10, 2L to 20, 3L to 30),
        )
        assertEquals(901L, rewards.values.sum(), "多人集火 Boss 分红总额必须严格守恒")
        // 玩家 2: floor(541*20/60) = 180; 玩家 3: floor(541*30/60) = 270; 玩家 1: 360 + floor(541*10/60)=90 + 余数 1 = 451
        assertEquals(451L, rewards[1L])
        assertEquals(180L, rewards[2L])
        assertEquals(270L, rewards[3L])

        // 普通鱼尾刀独得
        val lastHit = FishCombatManager.computeRewardDistribution(
            totalRewardBeans = 78L,
            rewardMode = FishConfigModule.REWARD_MODE_LAST_HIT,
            killerPlayerId = 2L,
            playerId2DamageMap = linkedMapOf(1L to 40, 2L to 5),
        )
        assertEquals(mapOf(2L to 78L), lastHit)
    }

    @Test
    fun specialFishesExecuteLightningFreezeAndBombCorrectly() {
        val state = createTestState()
        val tierConfig = FishConfigModule.getEnabledTier(1)!!
        val seat0 = createSeat(seat = 0, playerId = 1001L, bullets = 100L)
        state.seatIndex2SeatStateArray[0] = seat0

        // 1. 闪电电鳗：320px 内最多连锁 5 条普通/中型鱼，不波及 Boss 与其他特技鱼
        val eel = createDummyFish(fishId = 10L, speciesId = 201, hp = 1, rewardBeans = 40L, specialType = FishConfigModule.SPECIAL_LIGHTNING)
        state.fishId2FishEntityMap[eel.fishId] = eel
        for (i in 1..6) {
            val small = createDummyFish(
                fishId = 100L + i,
                speciesId = 101,
                hp = i * 2,
                rewardBeans = 3L,
                x = 640.0 + i * 20.0,
                y = 360.0,
            )
            state.fishId2FishEntityMap[small.fishId] = small
        }
        val boss = createDummyFish(
            fishId = 200L,
            speciesId = 112,
            hp = 450,
            rewardBeans = 900L,
            isBoss = true,
            x = 650.0,
            y = 360.0,
        )
        state.fishId2FishEntityMap[boss.fishId] = boss

        FishCombatManager.applyDamageToFish(
            state = state,
            tierConfig = tierConfig,
            fish = eel,
            fishPos = FishPoint2D(640.0, 360.0),
            bulletId = 1L,
            attackerPlayerId = 1001L,
            attackerSeat = 0,
            attackerNickname = "P1",
            attackerGameNodeId = NodeId(1),
            rawDamage = 1,
            allowSpecialTrigger = true,
        )
        assertFalse(state.fishId2FishEntityMap.containsKey(10L), "闪电电鳗应已死亡")
        // 前 5 条血量最低的小鱼应全部被连锁击杀，第 6 条（hp=12）幸存，Boss 血量未受闪电影响
        assertEquals(12, state.fishId2FishEntityMap[106L]?.hp)
        assertEquals(450, state.fishId2FishEntityMap[200L]?.hp)
        assertEquals(6, seat0.sessionFishCaught, "电鳗本身 + 5 条连锁小鱼共 6 条")

        // 2. 冰冻水母：触发 5000ms 全场定身
        val jelly = createDummyFish(fishId = 20L, speciesId = 202, hp = 1, rewardBeans = 45L, specialType = FishConfigModule.SPECIAL_FREEZE)
        state.fishId2FishEntityMap[jelly.fishId] = jelly
        FishCombatManager.applyDamageToFish(
            state = state,
            tierConfig = tierConfig,
            fish = jelly,
            fishPos = FishPoint2D(640.0, 360.0),
            bulletId = 2L,
            attackerPlayerId = 1001L,
            attackerSeat = 0,
            attackerNickname = "P1",
            attackerGameNodeId = NodeId(1),
            rawDamage = 1,
            allowSpecialTrigger = true,
        )
        assertEquals(state.sceneTimeMs + 5000L, state.freezeUntilSceneTimeMs)

        // 3. 爆裂河豚：240px 内包含 Boss 在内全部鱼吃范围伤害
        val bombFish = createDummyFish(fishId = 30L, speciesId = 203, hp = 1, rewardBeans = 50L, specialType = FishConfigModule.SPECIAL_BOMB)
        state.fishId2FishEntityMap[bombFish.fishId] = bombFish
        FishCombatManager.applyDamageToFish(
            state = state,
            tierConfig = tierConfig,
            fish = bombFish,
            fishPos = FishPoint2D(640.0, 360.0),
            bulletId = 3L,
            attackerPlayerId = 1001L,
            attackerSeat = 0,
            attackerNickname = "P1",
            attackerGameNodeId = NodeId(1),
            rawDamage = 1,
            allowSpecialTrigger = true,
        )
        assertEquals(410, state.fishId2FishEntityMap[200L]?.hp, "Boss 应受到爆裂河豚 40 点范围爆破伤害")
        assertFalse(state.fishId2FishEntityMap.containsKey(106L), "第 6 条小鱼应被范围爆破秒杀")
    }

    @Test
    fun enforces4SeatAnd10SpectatorLimitsDisconnectTimeoutAfkAndEmptyRecycle() {
        val state = createTestState()
        val actor = FishSceneActor(FishSceneActorId(state.roomId), ActorGroup(ActorRegistry()))
        actor.state = state

        // 4 名玩家进房并依次入座 0..3
        for (i in 1..4) {
            val joinAns = FishSceneLifecycleManager.handleJoin(
                state,
                FishRoomJoinAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .setGameNodeId(1)
                    .setBrief(PlayerBrief.newBuilder().setPlayerId(i.toLong()).setNickname("P$i").build())
                    .build(),
            )
            assertEquals(ErrorCode.ErrOk, joinAns.code)
            val sitAns = FishSceneLifecycleManager.handleSitDown(
                state,
                FishRoomSitDownAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .setPlayerId(i.toLong())
                    .setGameNodeId(1)
                    .setBrief(PlayerBrief.newBuilder().setPlayerId(i.toLong()).setNickname("P$i").build())
                    .setTargetSeat(-1)
                    .setBringInBullets(50L)
                    .build(),
            )
            assertEquals(ErrorCode.ErrOk, sitAns.response.code)
            assertEquals(i - 1, sitAns.response.seat)
            assertTrue(sitAns.acceptedBringIn)
        }
        assertEquals(4, state.seatedCount())

        // 10 名观战玩家进房全部成功，第 11 名被拦截返回 FishRoomFull
        for (i in 11..20) {
            val joinAns = FishSceneLifecycleManager.handleJoin(
                state,
                FishRoomJoinAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .setGameNodeId(1)
                    .setBrief(PlayerBrief.newBuilder().setPlayerId(i.toLong()).setNickname("S$i").build())
                    .build(),
            )
            assertEquals(ErrorCode.ErrOk, joinAns.code)
        }
        assertEquals(10, state.spectatorCount())

        val overflowJoin = FishSceneLifecycleManager.handleJoin(
            state,
            FishRoomJoinAsk.newBuilder()
                .setRoomId(state.roomId)
                .setGameNodeId(1)
                .setBrief(PlayerBrief.newBuilder().setPlayerId(21L).setNickname("S21").build())
                .build(),
        )
        assertEquals(ErrorCode.FishRoomFull, overflowJoin.code)

        // 满 4 座时观战者一键入座返回 FishNoEmptySeat 且不接收带入子弹
        val fullSit = FishSceneLifecycleManager.handleSitDown(
            state,
            FishRoomSitDownAsk.newBuilder()
                .setRoomId(state.roomId)
                .setPlayerId(11L)
                .setGameNodeId(1)
                .setBrief(PlayerBrief.newBuilder().setPlayerId(11L).setNickname("S11").build())
                .setTargetSeat(-1)
                .setBringInBullets(20L)
                .build(),
        )
        assertEquals(ErrorCode.FishNoEmptySeat, fullSit.response.code)
        assertFalse(fullSit.acceptedBringIn)

        // 观战者 11 断线立即移除；在座玩家 1 断线进入 30s 宽限保护
        val specOff = FishSceneLifecycleManager.handlePlayerOffline(
            state,
            FishRoomPlayerOfflineAsk.newBuilder().setRoomId(state.roomId).setPlayerId(11L).build(),
        )
        assertTrue(specOff.removed)
        assertEquals(9, state.spectatorCount())

        val seatOff = FishSceneLifecycleManager.handlePlayerOffline(
            state,
            FishRoomPlayerOfflineAsk.newBuilder().setRoomId(state.roomId).setPlayerId(1L).build(),
        )
        assertFalse(seatOff.removed)
        assertFalse(state.findSeatByPlayerId(1L)!!.online)

        // 推进 30 秒：在座断线玩家 1 超时自动离座退房
        state.sceneTimeMs = 30_000L
        assertFalse(FishSceneLifecycleManager.checkTimeoutsAndRecycle(actor, state))
        assertNull(state.findSeatByPlayerId(1L))
        assertFalse(state.containsPlayer(1L))

        // 推进至 120 秒：其余 3 位一直未开火的在线座位触发 AFK 自动起立转为观战
        state.sceneTimeMs = 120_000L
        assertFalse(FishSceneLifecycleManager.checkTimeoutsAndRecycle(actor, state))
        assertEquals(0, state.seatedCount())
        assertTrue(state.spectatorCount() <= state.maxSpectators)

        // 清空全部玩家后推进 60 秒触发空房自动回收
        state.playerId2SpectatorMap.clear()
        state.emptySinceSceneTimeMs = state.sceneTimeMs
        state.sceneTimeMs += 60_000L
        assertTrue(FishSceneLifecycleManager.checkTimeoutsAndRecycle(actor, state))
        assertTrue(state.closed)
    }

    @Test
    fun fireValidationEnforcesCooldownAndBulletBalance() {
        val state = createTestState()
        state.sceneTimeMs = 1000L
        val seat0 = createSeat(seat = 0, playerId = 500L, bullets = 2L)
        state.seatIndex2SeatStateArray[0] = seat0

        val fire1 = FishCombatManager.handleFire(
            state,
            500L,
            FishFireReq.newBuilder().setAngle((-PI / 2.0).toFloat()).setCannonLevel(1).build(),
        )
        assertEquals(ErrorCode.ErrOk, fire1.code)
        assertEquals(1L, fire1.remainBullets)
        assertNotNull(state.bulletId2FishBulletMap[fire1.bulletId])

        // 冷却未满立即连发应被拦截
        val fireTooFast = FishCombatManager.handleFire(
            state,
            500L,
            FishFireReq.newBuilder().setAngle((-PI / 2.0).toFloat()).setCannonLevel(1).build(),
        )
        assertEquals(ErrorCode.FishFireTooFast, fireTooFast.code)

        // 推进冷却后尝试 2x 炮倍（余额 1 < 2）应返回子弹不足
        state.sceneTimeMs += 250L
        val fireNotEnough = FishCombatManager.handleFire(
            state,
            500L,
            FishFireReq.newBuilder().setAngle((-PI / 2.0).toFloat()).setCannonLevel(2).build(),
        )
        assertEquals(ErrorCode.FishBulletNotEnough, fireNotEnough.code)
    }

    private fun createTestState(): FishSceneActorState {
        return FishSceneActorState(
            roomId = 9001L,
            tierId = 1,
            tierName = "浅海初级场",
            minCannonLevel = 1,
            maxCannonLevel = 2,
            maxSeats = 4,
            maxSpectators = 10,
        )
    }

    private fun createSeat(seat: Int, playerId: Long, bullets: Long): FishSeatState {
        return FishSeatState(
            seat = seat,
            playerId = playerId,
            gameNodeId = NodeId(1),
            brief = PlayerBrief.newBuilder().setPlayerId(playerId).setNickname("Tester$playerId").build(),
            cannonLevel = 1,
            aimAngle = FishPathMathManager.getDefaultSeatAngle(seat),
            escrowedBullets = bullets,
        )
    }

    private fun createDummyFish(
        fishId: Long,
        speciesId: Int,
        spawnMotionTimeMs: Long = 0L,
        durationMs: Int = 10_000,
        hp: Int = 10,
        rewardBeans: Long = 10L,
        specialType: Int = FishConfigModule.SPECIAL_NONE,
        isBoss: Boolean = false,
        x: Double = 640.0,
        y: Double = 360.0,
    ): FishEntityState {
        return FishEntityState(
            fishId = fishId,
            speciesId = speciesId,
            spawnMotionTimeMs = spawnMotionTimeMs,
            durationMs = durationMs,
            pathType = FishPathType.FishPathLinear,
            points = listOf(FishPoint2D(x, y), FishPoint2D(x + 100.0, y)),
            params = emptyList(),
            radius = 24.0,
            maxHp = hp,
            hp = hp,
            rewardBeans = rewardBeans,
            rewardMode = if (isBoss) FishConfigModule.REWARD_MODE_SPLIT_BOSS else FishConfigModule.REWARD_MODE_LAST_HIT,
            specialType = specialType,
            isBoss = isBoss,
            broadcastKill = isBoss,
        )
    }
}
