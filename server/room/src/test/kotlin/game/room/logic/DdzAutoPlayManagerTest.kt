package game.room.logic

import game.common.nacos.NodeId
import game.common.service.SingletonFactory
import game.proto.DdzPatternType
import game.proto.PlayerBrief
import game.room.modules.ddz.manager.DdzAutoPlayManager
import game.room.modules.ddz.manager.DdzCardRuleManager
import game.room.modules.ddz.model.DdzRoomActorState
import game.room.modules.ddz.model.DdzRoomPlayerState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DdzAutoPlayManagerTest {
    private fun card(rank: Int, suit: Int = 0): Int = rank * 4 + suit
    private fun cardsOf(rank: Int, count: Int): List<Int> = (0 until count).map { card(rank, it) }

    @BeforeTest
    fun setUp() {
        SingletonFactory.clear()
        SingletonFactory.register(listOf(DdzCardRuleManager, DdzAutoPlayManager))
    }

    @AfterTest
    fun tearDown() {
        SingletonFactory.clear()
    }

    @Test
    fun bidsAccordingToHandPower() {
        // 王炸 + 两张 2 + 一副炸弹 -> 强牌必叫 3 分
        val strongHand = listOf(
            DdzCardRuleManager.BIG_JOKER,
            DdzCardRuleManager.SMALL_JOKER,
            card(DdzCardRuleManager.RANK_2, 0),
            card(DdzCardRuleManager.RANK_2, 1),
        ) + cardsOf(10, 4) + (0..8).map { card(it, 0) }
        assertEquals(3, DdzAutoPlayManager.decideBidScore(strongHand, currentHighestBid = 0))

        // 全是中小散牌 -> 首家或次家不叫，但第 3 位且此前无人叫分时必须兜底叫 1 分避免流局
        val weakHand = listOf(
            card(0, 0), card(1, 0), card(2, 0), card(4, 0), card(6, 0),
            card(7, 0), card(8, 0), card(9, 0), card(10, 0),
            card(0, 1), card(2, 1), card(4, 1), card(6, 1), card(8, 1),
            card(10, 1), card(1, 2), card(5, 2),
        )
        assertEquals(0, DdzAutoPlayManager.decideBidScore(weakHand, currentHighestBid = 0, bidTurnsCompleted = 0))
        assertEquals(1, DdzAutoPlayManager.decideBidScore(weakHand, currentHighestBid = 0, bidTurnsCompleted = 2))
        // 若前家已经有人叫分，末位弱牌仍可选择不叫（不会流局）
        assertEquals(0, DdzAutoPlayManager.decideBidScore(weakHand, currentHighestBid = 1, bidTurnsCompleted = 2))
    }

    @Test
    fun leadsMultiCardCombosAndDefendsSingleCardEnemy() {
        val state = buildPlayingState(landlordSeat = 0)
        val landlord = state.getPlayerBySeat(0)!!
        val farmer1 = state.getPlayerBySeat(1)!!
        val farmer2 = state.getPlayerBySeat(2)!!

        // 1. 常规首出：手里有 3-4-5-6-7 顺子 + 2，优先甩顺子减手数而不是只打单 3
        landlord.handCards.clear()
        landlord.handCards.addAll((0..4).map { card(it, 0) } + listOf(card(DdzCardRuleManager.RANK_2, 0), card(11, 0)))
        farmer1.handCards.addAll((0..9).map { card(it, 1) })
        farmer2.handCards.addAll((0..9).map { card(it, 2) })

        val lead = DdzAutoPlayManager.chooseLeadPlay(state, landlord)
        val leadPattern = DdzCardRuleManager.identifyForContext(lead, null)
        assertEquals(DdzPatternType.DdzPatternStraight, leadPattern?.patternType)

        // 2. 对手农民报单（剩 1 张）：地主手里有对子 44 和单牌 3、K，不应送单 3，应出对子 44
        landlord.handCards.clear()
        landlord.handCards.addAll(cardsOf(1, 2) + listOf(card(0, 0), card(10, 0)))
        farmer1.handCards.clear()
        farmer1.handCards.add(card(8, 1))
        val defensiveLead = DdzAutoPlayManager.chooseLeadPlay(state, landlord)
        assertEquals(DdzPatternType.DdzPatternPair, DdzCardRuleManager.identifyForContext(defensiveLead, null)?.patternType)

        // 3. 农民配合：农民 1 的下家是农民 2 且农民 2 报单（剩 1 张），农民 1 主动送最小单张放队友赢
        farmer1.handCards.clear()
        farmer1.handCards.addAll(cardsOf(5, 2) + listOf(card(0, 1), card(11, 1)))
        farmer2.handCards.clear()
        farmer2.handCards.add(card(12, 2))
        val feedLead = DdzAutoPlayManager.chooseLeadPlay(state, farmer1)
        assertEquals(listOf(card(0, 1)), feedLead)
    }

    @Test
    fun followsEnemyActivelyProtectsTeammateAndBombsWisely() {
        val state = buildPlayingState(landlordSeat = 0)
        val landlord = state.getPlayerBySeat(0)!!
        val farmer1 = state.getPlayerBySeat(1)!!
        val farmer2 = state.getPlayerBySeat(2)!!

        // 1. 地主打出对 5，农民 1 有对 8 与其他牌 -> 积极压制，不再呆板不出
        landlord.handCards.addAll((0..9).map { card(it, 0) })
        farmer1.handCards.addAll(cardsOf(5, 2) + listOf(card(1, 1), card(2, 1), card(9, 1)))
        farmer2.handCards.addAll((0..8).map { card(it, 2) })
        val lastPair5 = DdzCardRuleManager.identifyForContext(cardsOf(2, 2), null)!!

        val followEnemy = DdzAutoPlayManager.chooseFollowPlay(state, farmer1, lastPair5, lastPlaySeat = 0)
        assertNotNull(followEnemy, "面对地主打出的小对子，智能托管应积极压制")
        assertEquals(DdzPatternType.DdzPatternPair, DdzCardRuleManager.identifyForContext(followEnemy, lastPair5)?.patternType)

        // 2. 农民 1 打出单 A（控场大牌），农民 2 手里有单 2 -> 队友出了大牌，选择让牌不出
        farmer2.handCards.clear()
        farmer2.handCards.addAll(listOf(card(DdzCardRuleManager.RANK_2, 2), card(3, 2), card(4, 2), card(5, 2)))
        val lastSingleA = DdzCardRuleManager.identifyForContext(listOf(card(11, 1)), null)!!
        val followTeammate = DdzAutoPlayManager.chooseFollowPlay(state, farmer2, lastSingleA, lastPlaySeat = 1)
        assertNull(followTeammate, "面对农民队友打出的大牌，不应盲目抢压")

        // 3. 地主只剩 2 张且打出单 2，农民 2 手里只有炸弹 7777 + 对 9 -> 地主即将获胜，果断出炸弹拦截！
        landlord.handCards.clear()
        landlord.handCards.addAll(listOf(card(9, 0), card(10, 0)))
        farmer2.handCards.clear()
        farmer2.handCards.addAll(cardsOf(4, 4) + cardsOf(6, 2))
        val lastSingle2 = DdzCardRuleManager.identifyForContext(listOf(card(DdzCardRuleManager.RANK_2, 0)), null)!!
        val bombIntercept = DdzAutoPlayManager.chooseFollowPlay(state, farmer2, lastSingle2, lastPlaySeat = 0)
        assertNotNull(bombIntercept, "地主即将走完且无非炸弹压牌时，托管应果断出炸弹拦截")
        assertTrue(DdzCardRuleManager.identifyForContext(bombIntercept, lastSingle2)?.patternType == DdzPatternType.DdzPatternBomb)
    }

    private fun buildPlayingState(landlordSeat: Int): DdzRoomActorState {
        val state = DdzRoomActorState(
            roomId = 1002L,
            replayId = 2002L,
            tierId = 1,
            tierName = "新手场",
            baseScore = 10L,
            maxMultiplier = 32,
            scoreWinDelta = 10,
            scoreLoseDelta = -10,
        )
        state.turnState.landlordSeat = landlordSeat
        for (seat in 0..2) {
            val brief = PlayerBrief.newBuilder()
                .setPlayerId(200L + seat)
                .setNickname("AI测试$seat")
                .setBeans(1000L)
                .setScore(1000)
                .build()
            val p = DdzRoomPlayerState(
                seat = seat,
                brief = brief,
                gameNodeId = NodeId(1),
                isLandlord = seat == landlordSeat,
            )
            state.seat2PlayerStateMap[seat] = p
            state.playerId2SeatMap[p.playerId] = seat
        }
        return state
    }
}
