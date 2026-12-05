package game.room.logic

import com.google.gson.JsonParser
import game.common.modules.ddz.config.DdzConfigModule
import game.common.nacos.NodeId
import game.common.xls.Tables
import game.proto.DdzPhase
import game.proto.DdzSpringType
import game.proto.PlayerBrief
import game.room.modules.ddz.manager.DdzCardRuleManager
import game.room.modules.ddz.manager.DdzRoomLifecycleManager
import game.room.modules.ddz.manager.DdzRoomPlayManager
import game.room.modules.ddz.model.DdzRoomActorState
import game.room.modules.ddz.model.DdzRoomPlayerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DdzRoomEngineTest {
    @Test
    fun loadsDdzConfigModuleCorrectly() {
        val tables = Tables { tableName ->
            val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("config/json/$tableName.json"))
            stream.bufferedReader().use { reader ->
                JsonParser.parseReader(reader)
            }
        }
        DdzConfigModule.loadConfig(tables)
        assertEquals(3, DdzConfigModule.enabledTierList.size)
        assertEquals(10L, DdzConfigModule.getEnabledTier(1)?.baseScore)
        assertEquals(50L, DdzConfigModule.getEnabledTier(2)?.baseScore)
        assertEquals(200L, DdzConfigModule.getEnabledTier(3)?.baseScore)
        assertEquals(15, DdzConfigModule.bidTimeoutSec)
        assertEquals(20, DdzConfigModule.playTimeoutSec)
        assertEquals(1200, DdzConfigModule.trusteeDelayMs)
        assertEquals(3, DdzConfigModule.maxRedealCount)
    }

    @Test
    fun enforcesValidBidRules() {
        assertTrue(DdzRoomPlayManager.isValidBidScore(0, 0))
        assertTrue(DdzRoomPlayManager.isValidBidScore(1, 0))
        assertTrue(DdzRoomPlayManager.isValidBidScore(2, 1))
        assertTrue(DdzRoomPlayManager.isValidBidScore(3, 2))
        assertFalse(DdzRoomPlayManager.isValidBidScore(1, 1))
        assertFalse(DdzRoomPlayManager.isValidBidScore(2, 2))
        assertFalse(DdzRoomPlayManager.isValidBidScore(4, 0))
        assertFalse(DdzRoomPlayManager.isValidBidScore(-1, 0))
    }

    @Test
    fun enforcesAntiCheatSnapshotIsolation() {
        val state = buildTestState()
        state.bottomCards.addAll(listOf(53, 52, 51))
        state.getPlayerBySeat(0)!!.resetForNewDeal((0 until 17).toList())
        state.getPlayerBySeat(1)!!.resetForNewDeal((17 until 34).toList())
        state.getPlayerBySeat(2)!!.resetForNewDeal((34 until 51).toList())
        state.turnState.phase = DdzPhase.DdzPhaseBidding

        val snap0 = DdzRoomLifecycleManager.buildSnapshotForPlayer(state, state.getPlayerBySeat(0)!!)
        assertEquals(0, snap0.mySeat)
        assertEquals((0 until 17).toList(), snap0.myCardsList)
        assertTrue(snap0.bottomCardsList.isEmpty(), "叫分期底牌必须对所有玩家隐藏")
        assertEquals(17, snap0.seatsList[1].cardCount)

        state.turnState.phase = DdzPhase.DdzPhasePlaying
        state.turnState.landlordSeat = 1
        val snap0Playing = DdzRoomLifecycleManager.buildSnapshotForPlayer(state, state.getPlayerBySeat(0)!!)
        assertEquals(listOf(53, 52, 51), snap0Playing.bottomCardsList, "定地主后底牌公开")
    }

    @Test
    fun evaluatesSpringAndAntiSpringCorrectly() {
        val state = buildTestState()
        state.turnState.landlordSeat = 0
        state.getPlayerBySeat(0)!!.playCount = 4
        state.getPlayerBySeat(1)!!.playCount = 0
        state.getPlayerBySeat(2)!!.playCount = 0
        assertEquals(DdzSpringType.DdzSpringLandlord, DdzRoomPlayManager.evaluateSpringType(state, winnerSeat = 0))

        state.getPlayerBySeat(1)!!.playCount = 1
        assertEquals(DdzSpringType.DdzSpringNone, DdzRoomPlayManager.evaluateSpringType(state, winnerSeat = 0))

        state.getPlayerBySeat(0)!!.playCount = 1
        assertEquals(DdzSpringType.DdzSpringFarmer, DdzRoomPlayManager.evaluateSpringType(state, winnerSeat = 2))

        state.getPlayerBySeat(0)!!.playCount = 2
        assertEquals(DdzSpringType.DdzSpringNone, DdzRoomPlayManager.evaluateSpringType(state, winnerSeat = 2))
    }

    @Test
    fun computesTwoPhaseZeroInflationRewards() {
        // 情况 A：地主胜，两农民共实扣 350（其中 1 名农民破产保护只扣了 150），地主实得 350，严格守恒
        val landlordWinRewards = DdzRoomLifecycleManager.computeTwoPhaseRewards(
            landlordSeat = 0,
            winnerSeat = 0,
            totalActualDeducted = 350L,
            seats = listOf(0, 1, 2),
        )
        assertEquals(350L, landlordWinRewards[0])
        assertEquals(350L, landlordWinRewards.values.sum())

        // 情况 B：农民胜，地主破产保护只实扣了 201 豆（奇数），出完最后一手的农民（座位 2）拿 101 豆，另一农民拿 100 豆，严格守恒
        val farmerWinRewards = DdzRoomLifecycleManager.computeTwoPhaseRewards(
            landlordSeat = 0,
            winnerSeat = 2,
            totalActualDeducted = 201L,
            seats = listOf(0, 1, 2),
        )
        assertEquals(100L, farmerWinRewards[1])
        assertEquals(101L, farmerWinRewards[2])
        assertEquals(201L, farmerWinRewards.values.sum())
    }

    private fun buildTestState(): DdzRoomActorState {
        val state = DdzRoomActorState(
            roomId = 1001L,
            replayId = 2001L,
            tierId = 1,
            tierName = "新手场",
            baseScore = 10L,
            maxMultiplier = 32,
            scoreWinDelta = 10,
            scoreLoseDelta = -10,
        )
        for (seat in 0..2) {
            val brief = PlayerBrief.newBuilder()
                .setPlayerId(100L + seat)
                .setNickname("测试玩家$seat")
                .setBeans(1000L)
                .setScore(1000)
                .build()
            val playerState = DdzRoomPlayerState(seat = seat, brief = brief, gameNodeId = NodeId(1))
            state.seat2PlayerStateMap[seat] = playerState
            state.playerId2SeatMap[playerState.playerId] = seat
        }
        assertEquals(DdzCardRuleManager.TOTAL_CARDS, 54)
        return state
    }
}
