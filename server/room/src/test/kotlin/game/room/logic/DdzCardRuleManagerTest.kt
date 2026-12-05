package game.room.logic

import game.proto.DdzPatternType
import game.room.modules.ddz.manager.DdzCardRuleManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DdzCardRuleManagerTest {
    private fun card(rank: Int, suit: Int = 0): Int = rank * 4 + suit

    private fun cardsOf(rank: Int, count: Int): List<Int> = (0 until count).map { card(rank, it) }

    @Test
    fun identifiesAll14StandardPatterns() {
        // 1. Single
        val single = DdzCardRuleManager.identifyForContext(listOf(card(0, 0)), null)
        assertEquals(DdzPatternType.DdzPatternSingle, single?.patternType)
        assertEquals(0, single?.mainRank)

        // 2. Pair
        val pair = DdzCardRuleManager.identifyForContext(cardsOf(5, 2), null)
        assertEquals(DdzPatternType.DdzPatternPair, pair?.patternType)
        assertEquals(5, pair?.mainRank)

        // 3. Triple
        val triple = DdzCardRuleManager.identifyForContext(cardsOf(7, 3), null)
        assertEquals(DdzPatternType.DdzPatternTriple, triple?.patternType)
        assertEquals(7, triple?.mainRank)

        // 4. TripleWithOne
        val tripleOne = DdzCardRuleManager.identifyForContext(cardsOf(8, 3) + listOf(card(0, 0)), null)
        assertEquals(DdzPatternType.DdzPatternTripleWithOne, tripleOne?.patternType)
        assertEquals(8, tripleOne?.mainRank)

        // 5. TripleWithPair
        val triplePair = DdzCardRuleManager.identifyForContext(cardsOf(9, 3) + cardsOf(2, 2), null)
        assertEquals(DdzPatternType.DdzPatternTripleWithPair, triplePair?.patternType)
        assertEquals(9, triplePair?.mainRank)

        // 6. Straight (3-4-5-6-7)
        val straight = DdzCardRuleManager.identifyForContext((0..4).map { card(it, 0) }, null)
        assertEquals(DdzPatternType.DdzPatternStraight, straight?.patternType)
        assertEquals(0, straight?.mainRank)
        assertEquals(5, straight?.chainLength)

        // 7. DoubleStraight (33-44-55)
        val doubleStraight = DdzCardRuleManager.identifyForContext((0..2).flatMap { cardsOf(it, 2) }, null)
        assertEquals(DdzPatternType.DdzPatternDoubleStraight, doubleStraight?.patternType)
        assertEquals(3, doubleStraight?.chainLength)

        // 8. Airplane (333-444)
        val airplane = DdzCardRuleManager.identifyForContext(cardsOf(0, 3) + cardsOf(1, 3), null)
        assertEquals(DdzPatternType.DdzPatternAirplane, airplane?.patternType)
        assertEquals(2, airplane?.chainLength)

        // 9. AirplaneWithSingle (333-444 + 7 + 9)
        val planeSingle = DdzCardRuleManager.identifyForContext(
            cardsOf(0, 3) + cardsOf(1, 3) + listOf(card(4, 0), card(6, 0)),
            null,
        )
        assertEquals(DdzPatternType.DdzPatternAirplaneWithSingle, planeSingle?.patternType)
        assertEquals(2, planeSingle?.chainLength)

        // 10. AirplaneWithPair (333-444 + 77 + 99)
        val planePair = DdzCardRuleManager.identifyForContext(
            cardsOf(0, 3) + cardsOf(1, 3) + cardsOf(4, 2) + cardsOf(6, 2),
            null,
        )
        assertEquals(DdzPatternType.DdzPatternAirplaneWithPair, planePair?.patternType)
        assertEquals(2, planePair?.chainLength)

        // 11. FourWithTwoSingle (5555 + 3 + 4, and also 5555 + 33)
        val fourSingle = DdzCardRuleManager.identifyForContext(cardsOf(2, 4) + listOf(card(0, 0), card(1, 0)), null)
        assertEquals(DdzPatternType.DdzPatternFourWithTwoSingle, fourSingle?.patternType)
        val fourWithPairSplit = DdzCardRuleManager.identifyForContext(cardsOf(2, 4) + cardsOf(0, 2), null)
        assertEquals(DdzPatternType.DdzPatternFourWithTwoSingle, fourWithPairSplit?.patternType)

        // 12. FourWithTwoPair (5555 + 33 + 44)
        val fourPair = DdzCardRuleManager.identifyForContext(cardsOf(2, 4) + cardsOf(0, 2) + cardsOf(1, 2), null)
        assertEquals(DdzPatternType.DdzPatternFourWithTwoPair, fourPair?.patternType)

        // 13. Bomb (AAAA)
        val bomb = DdzCardRuleManager.identifyForContext(cardsOf(11, 4), null)
        assertEquals(DdzPatternType.DdzPatternBomb, bomb?.patternType)

        // 14. Rocket (Small + Big Joker)
        val rocket = DdzCardRuleManager.identifyForContext(
            listOf(DdzCardRuleManager.SMALL_JOKER, DdzCardRuleManager.BIG_JOKER),
            null,
        )
        assertEquals(DdzPatternType.DdzPatternRocket, rocket?.patternType)
    }

    @Test
    fun rejectsInvalidPatternsAndTwoInChains() {
        // 顺子含 2 非法（10-J-Q-K-A-2）
        assertNull(DdzCardRuleManager.identifyForContext((7..12).map { card(it, 0) }, null))
        // 4 张顺子非法
        assertNull(DdzCardRuleManager.identifyForContext((0..3).map { card(it, 0) }, null))
        // 2 对连对非法
        assertNull(DdzCardRuleManager.identifyForContext(cardsOf(0, 2) + cardsOf(1, 2), null))
        // 含 2 的飞机非法
        assertNull(DdzCardRuleManager.identifyForContext(cardsOf(11, 3) + cardsOf(12, 3), null))
        // 重复牌非法
        assertNull(DdzCardRuleManager.identifyForContext(listOf(0, 0), null))
    }

    @Test
    fun resolvesAmbiguousAirplaneSplitsByContext() {
        // 444555666777 (12 张)：首出优先识别为 4 连纯飞机
        val ambiguous12 = (1..4).flatMap { cardsOf(it, 3) }
        val leadPattern = DdzCardRuleManager.identifyForContext(ambiguous12, null)
        assertNotNull(leadPattern)
        assertEquals(DdzPatternType.DdzPatternAirplane, leadPattern.patternType)
        assertEquals(4, leadPattern.chainLength)

        // 若上家出的是 3 连飞机带 3 单（333444555 + 8 + 9 + 10），同组 12 张牌可按 3 连飞机带 3 单（555666777 带 444）压制！
        val lastPlaneSingle = DdzCardRuleManager.identifyForContext(
            (0..2).flatMap { cardsOf(it, 3) } + listOf(card(5, 0), card(6, 0), card(7, 0)),
            null,
        )
        assertNotNull(lastPlaneSingle)
        assertEquals(DdzPatternType.DdzPatternAirplaneWithSingle, lastPlaneSingle.patternType)

        val followPattern = DdzCardRuleManager.identifyForContext(ambiguous12, lastPlaneSingle)
        assertNotNull(followPattern)
        assertEquals(DdzPatternType.DdzPatternAirplaneWithSingle, followPattern.patternType)
        assertEquals(3, followPattern.chainLength)
        assertEquals(2, followPattern.mainRank) // 5-6-7
        assertTrue(DdzCardRuleManager.canBeat(followPattern, lastPlaneSingle))
    }

    @Test
    fun enforcesComparisonAndHintPriority() {
        val straight5Low = DdzCardRuleManager.identifyForContext((0..4).map { card(it, 0) }, null)!!
        val straight5High = DdzCardRuleManager.identifyForContext((1..5).map { card(it, 0) }, null)!!
        val straight6 = DdzCardRuleManager.identifyForContext((1..6).map { card(it, 0) }, null)!!
        val bomb3 = DdzCardRuleManager.identifyForContext(cardsOf(0, 4), null)!!
        val bomb4 = DdzCardRuleManager.identifyForContext(cardsOf(1, 4), null)!!
        val rocket = DdzCardRuleManager.identifyForContext(
            listOf(DdzCardRuleManager.SMALL_JOKER, DdzCardRuleManager.BIG_JOKER),
            null,
        )!!

        assertTrue(DdzCardRuleManager.canBeat(straight5High, straight5Low))
        assertFalse(DdzCardRuleManager.canBeat(straight6, straight5Low))
        assertTrue(DdzCardRuleManager.canBeat(bomb3, straight5High))
        assertTrue(DdzCardRuleManager.canBeat(bomb4, bomb3))
        assertFalse(DdzCardRuleManager.canBeat(bomb3, bomb4))
        assertTrue(DdzCardRuleManager.canBeat(rocket, bomb4))
        assertFalse(DdzCardRuleManager.canBeat(bomb4, rocket))

        // 提示引擎：对子 5 应先推荐对子 6，再推荐炸弹 8，再推荐火箭
        val lastPair5 = DdzCardRuleManager.identifyForContext(cardsOf(2, 2), null)!!
        val hand = cardsOf(3, 2) + cardsOf(5, 4) + listOf(DdzCardRuleManager.SMALL_JOKER, DdzCardRuleManager.BIG_JOKER)
        val hints = DdzCardRuleManager.findBeatCandidates(hand, lastPair5)
        assertEquals(3, hints.size)
        assertEquals(DdzPatternType.DdzPatternPair, DdzCardRuleManager.identifyForContext(hints[0], lastPair5)?.patternType)
        assertEquals(DdzPatternType.DdzPatternBomb, DdzCardRuleManager.identifyForContext(hints[1], lastPair5)?.patternType)
        assertEquals(DdzPatternType.DdzPatternRocket, DdzCardRuleManager.identifyForContext(hints[2], lastPair5)?.patternType)
    }
}
