package game.room.logic

import game.room.modules.mj.actor.MjRoomActor
import com.google.gson.JsonParser
import game.common.actor.Actor
import game.common.actor.ActorGroup
import game.common.actor.ActorRegistry
import game.common.modules.mj.config.MjConfigModule
import game.common.nacos.NodeId
import game.common.service.SingletonFactory
import game.common.xls.Tables
import game.proto.MjClaimWindowKind
import game.proto.MjMeldType
import game.proto.MjPhase
import game.proto.PlayerBrief
import game.room.modules.mj.manager.MjRoomClaimManager
import game.room.modules.mj.manager.MjRoomLifecycleManager
import game.room.modules.mj.manager.MjRoomPlayManager
import game.room.modules.mj.manager.MjRoomTimerManager
import game.room.modules.mj.manager.MjRuleManager
import game.room.modules.mj.model.MjMeldRecord
import game.room.modules.mj.actor.MjRoomActorId
import game.room.modules.mj.actor.MjRoomActorState
import game.room.modules.mj.model.MjRoomPlayerState
import game.room.modules.mj.model.MjSubmittedClaim
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MjRoomEngineTest {
    @BeforeTest
    fun setUpSingletons() {
        SingletonFactory.register(
            listOf(
                MjRuleManager,
                MjRoomLifecycleManager,
                MjRoomPlayManager,
                MjRoomClaimManager,
                MjRoomTimerManager,
            ),
        )
    }

    @Test
    fun loadsMjConfigModuleCorrectly() {
        val tables = Tables { tableName ->
            val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("config/json/$tableName.json"))
            stream.bufferedReader().use { reader ->
                JsonParser.parseReader(reader)
            }
        }
        MjConfigModule.loadConfig(tables)
        assertEquals(3, MjConfigModule.enabledTierList.size)
        assertEquals(10L, MjConfigModule.getEnabledTier(1)?.baseScore)
        assertEquals(50L, MjConfigModule.getEnabledTier(2)?.baseScore)
        assertEquals(200L, MjConfigModule.getEnabledTier(3)?.baseScore)
        assertEquals(15, MjConfigModule.discardTimeoutSec)
        assertEquals(10, MjConfigModule.claimTimeoutSec)
        assertEquals(1200, MjConfigModule.trusteeDelayMs)
    }

    @Test
    fun enforcesAntiCheatSnapshotAndAnGangPrivacy() {
        val state = buildTestState()
        val p0 = state.getPlayerBySeat(0)!!
        val p1 = state.getPlayerBySeat(1)!!
        p0.handCards.addAll(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 9))
        p0.melds.add(MjMeldRecord(MjMeldType.MjMeldAnGang, 31, listOf(31, 31, 31, 31), fromSeat = 0))
        p1.handCards.addAll(listOf(10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22))
        p1.melds.add(MjMeldRecord(MjMeldType.MjMeldAnGang, 32, listOf(32, 32, 32, 32), fromSeat = 1))

        val snap0 = MjRoomLifecycleManager.buildSnapshotForPlayer(state, p0)
        assertEquals(0, snap0.mySeat)
        assertEquals(p0.handCards, snap0.myCardsList)
        // 本人暗杠可见真实牌面，他家暗杠隐藏牌面
        assertEquals(31, snap0.seatsList[0].meldsList[0].targetTile)
        assertEquals(listOf(31, 31, 31, 31), snap0.seatsList[0].meldsList[0].tilesList)
        assertEquals(-1, snap0.seatsList[1].meldsList[0].targetTile)
        assertTrue(snap0.seatsList[1].meldsList[0].tilesList.isEmpty())
    }

    @Test
    fun computesMultiHuBankruptProportionalConservation() {
        // 放炮者座位 1，座位 2 理论应收 100，座位 3 理论应收 200，总理论 300；放炮者破产仅实扣 100 豆
        // 座位 2（逆时针距离 1）应得 floor(100*100/300)=33 + 余数 1 = 34；座位 3（距离 2）应得 floor(100*200/300)=66
        val rewards = MjRoomLifecycleManager.computeWinnerRewards(
            loserSeat = 1,
            winnerSeat2PlannedMap = mapOf(2 to 100L, 3 to 200L),
            totalActualDeducted = 100L,
        )
        assertEquals(34L, rewards[2])
        assertEquals(66L, rewards[3])
        assertEquals(100L, rewards.values.sum(), "多人同胡实分总额必须与放炮者实扣严格守恒")

        // 单赢家直接获得全部实扣总额
        val singleRewards = MjRoomLifecycleManager.computeWinnerRewards(
            loserSeat = 0,
            winnerSeat2PlannedMap = mapOf(2 to 320L),
            totalActualDeducted = 185L,
        )
        assertEquals(185L, singleRewards[2])
    }

    @Test
    fun claimWindowEarlyResolutionAndPassHuLock() {
        val state = buildTestState()
        state.wallTiles.addAll(List(136) { 27 })
        state.wallHeadIndex = 53
        state.wallTailIndex = 135

        // 座位 0 打出 3万(2)；座位 1（下家）可吃 1,2万(0,1)；座位 2 可碰 3万(2,2)
        val p1 = state.getPlayerBySeat(1)!!
        val p2 = state.getPlayerBySeat(2)!!
        p1.handCards.addAll(listOf(0, 1, 9, 10, 11, 18, 19, 20, 27, 27, 28, 28, 29))
        p2.handCards.addAll(listOf(2, 2, 9, 10, 11, 18, 19, 20, 27, 27, 28, 28, 30))

        val window = MjRoomClaimManager.tryOpenDiscardClaimWindow(
            state = state,
            sourceSeat = 0,
            targetTile = 2,
            isHaiDiCandidate = false,
            isDiHuCandidate = false,
        )
        assertNotNull(window)
        assertEquals(MjPhase.MjPhaseClaimWindow, state.phase)
        assertTrue(1 in window.seat2OptionMap)
        assertTrue(2 in window.seat2OptionMap)
        assertTrue(window.seat2OptionMap[1]!!.chiOptions.contains(0 to 1))
        assertTrue(window.seat2OptionMap[2]!!.canPeng)

        // 座位 1 先提交吃：因座位 2 可碰未表态，必须暂存等待
        val fakeActor = createTestActor(state)
        MjRoomClaimManager.submitClaimAndEvaluate(
            fakeActor,
            MjSubmittedClaim(seat = 1, actionType = MjSubmittedClaim.ACTION_CHI, handTile1 = 0, handTile2 = 1),
        )
        assertEquals(MjPhase.MjPhaseClaimWindow, state.phase, "高优先级碰未表态前不可提前执行吃")

        // 座位 2 提交过牌：立即兑现座位 1 的吃牌！
        MjRoomClaimManager.submitClaimAndEvaluate(
            fakeActor,
            MjSubmittedClaim(seat = 2, actionType = MjSubmittedClaim.ACTION_PASS),
        )
        assertEquals(MjPhase.MjPhaseWaitDiscard, state.phase)
        assertEquals(1, state.currentTurnSeat)
        assertEquals(1, p1.melds.size)
        assertEquals(MjMeldType.MjMeldChi, p1.melds[0].meldType)
        assertEquals(listOf(0, 1, 2), p1.melds[0].tiles)
        state.cancelTurnTimer()
    }

    @Test
    fun claimWindowTimeoutPassesWithoutEnablingTrusteeAndLocksPassHu() {
        val state = buildTestState()
        state.wallTiles.addAll(List(136) { 27 })
        state.wallHeadIndex = 53
        state.wallTailIndex = 135

        // 座位 2 听 3万(2)
        val p2 = state.getPlayerBySeat(2)!!
        p2.handCards.addAll(listOf(0, 1, 9, 10, 11, 18, 19, 20, 27, 27, 27, 31, 31))
        assertFalse(p2.trustee)
        assertFalse(p2.passHuLocked)

        val window = MjRoomClaimManager.tryOpenDiscardClaimWindow(
            state = state,
            sourceSeat = 0,
            targetTile = 2,
            isHaiDiCandidate = false,
            isDiHuCandidate = false,
        )
        assertNotNull(window)
        assertTrue(window.seat2OptionMap[2]!!.canHu)

        // 模拟响应窗口超时到期
        window.windowDeadlineNano = System.nanoTime() - 1_000_000L
        val fakeActor = createTestActor(state)
        MjRoomTimerManager.handleTurnTimeout(fakeActor, expectedTurnSeq = state.turnSeq)

        assertFalse(p2.trustee, "响应窗口超时仅自动过牌，不得强制切入托管")
        assertTrue(p2.passHuLocked, "放弃可胡牌后必须触发本巡过水不胡锁定")
        assertEquals(MjPhase.MjPhaseWaitDiscard, state.phase)
        assertEquals(1, state.currentTurnSeat, "全员过牌后轮转下家摸牌")

        // 同巡内再次出现 3万 点炮时，因 passHuLocked=true 不可再触发胡牌提示（上家打出仍可吃但 canHu 必须为 false）
        val secondWindow = MjRoomClaimManager.tryOpenDiscardClaimWindow(
            state = state,
            sourceSeat = 1,
            targetTile = 2,
            isHaiDiCandidate = false,
            isDiHuCandidate = false,
        )
        assertNotNull(secondWindow)
        assertFalse(secondWindow.seat2OptionMap[2]!!.canHu, "过水不胡锁定期间不得向该玩家开放点炮胡")
        // 非上家打出 3万 时，既不可吃又因过水不可胡 -> 无窗口
        val thirdWindow = MjRoomClaimManager.tryOpenDiscardClaimWindow(
            state = state,
            sourceSeat = 0,
            targetTile = 2,
            isHaiDiCandidate = false,
            isDiHuCandidate = false,
        )
        assertNull(thirdWindow, "过水不胡锁定期间非上家打出不得开启点炮窗口")
        state.cancelTurnTimer()
    }

    @Test
    fun qiangGangWindowOpensOnBuGangAndPassesToTailDraw() {
        val state = buildTestState()
        state.wallTiles.addAll(List(136) { 28 })
        state.wallHeadIndex = 53
        state.wallTailIndex = 135
        state.wallTiles[135] = 33 // 牌尾补摸白板

        val p0 = state.getPlayerBySeat(0)!!
        p0.melds.add(MjMeldRecord(MjMeldType.MjMeldPeng, 2, listOf(2, 2, 2), fromSeat = 1))
        p0.handCards.addAll(listOf(2, 9, 10, 11, 18, 19, 20, 27, 27, 28, 29))
        p0.drawnTile = 2

        // 座位 2 听 3万(2)，可抢杠胡
        val p2 = state.getPlayerBySeat(2)!!
        p2.handCards.addAll(listOf(0, 1, 9, 10, 11, 18, 19, 20, 27, 27, 27, 31, 31))

        val qgWindow = MjRoomClaimManager.tryOpenQiangGangWindow(state, sourceSeat = 0, targetTile = 2)
        assertNotNull(qgWindow)
        assertEquals(MjPhase.MjPhaseQiangGangWindow, state.phase)
        assertEquals(MjClaimWindowKind.MjClaimWindowQiangGang, qgWindow.windowKind)
        assertTrue(qgWindow.seat2OptionMap[2]!!.canHu)

        val fakeActor = createTestActor(state)
        // 座位 2 放弃抢杠胡 -> 补杠成立并从牌尾补摸 33(白板)
        MjRoomClaimManager.submitClaimAndEvaluate(
            fakeActor,
            MjSubmittedClaim(seat = 2, actionType = MjSubmittedClaim.ACTION_PASS),
        )
        assertEquals(MjPhase.MjPhaseWaitDiscard, state.phase)
        assertEquals(0, state.currentTurnSeat)
        assertEquals(MjMeldType.MjMeldBuGang, p0.melds[0].meldType)
        assertEquals(33, p0.drawnTile)
        assertTrue(state.gangDrawFlag)
        state.cancelTurnTimer()
    }

    private fun buildTestState(): MjRoomActorState {
        val state = MjRoomActorState(
            roomId = 3001L,
            replayId = 4001L,
            tierId = 1,
            tierName = "新手场",
            baseScore = 10L,
            maxMultiplier = 32,
            scoreWinDelta = 10,
            scoreLoseDelta = -10,
        )
        for (seat in 0..3) {
            val brief = PlayerBrief.newBuilder()
                .setPlayerId(1000L + seat)
                .setNickname("雀友$seat")
                .setBeans(1000L)
                .setScore(1000)
                .build()
            val playerState = MjRoomPlayerState(
                seat = seat,
                brief = brief,
                gameNodeId = NodeId(1),
                online = false,
            )
            state.seat2PlayerStateMap[seat] = playerState
            state.playerId2SeatMap[playerState.playerId] = seat
        }
        return state
    }

    private fun createTestActor(state: MjRoomActorState): MjRoomActor {
        val actorGroup = ActorGroup<MjRoomActorId, MjRoomActorState>(ActorRegistry())
        val actor = Actor(MjRoomActorId(state.roomId), actorGroup)
        actor.state = state
        return actor
    }
}
