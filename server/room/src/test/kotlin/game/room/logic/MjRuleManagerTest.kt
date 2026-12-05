package game.room.logic

import game.proto.MjFanType
import game.proto.MjMeldType
import game.room.modules.mj.manager.MjRuleManager
import game.room.modules.mj.model.MjMeldRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MjRuleManagerTest {
    @Test
    fun generatesValid136TileDeck() {
        val deck = MjRuleManager.createShuffledDeck()
        assertEquals(136, deck.size)
        val counts = IntArray(34)
        for (tile in deck) {
            assertTrue(tile in 0..33)
            counts[tile] += 1
        }
        for (tileType in 0..33) {
            assertEquals(4, counts[tileType], "牌种 $tileType 必须恰好 4 张")
        }
    }

    @Test
    fun evaluatesPingHuAndMenQingAndZiMo() {
        // 123万 456筒 789条 + 东碰(副露) + 99万，非门清点炮平胡 0 番 = 1 倍
        val pengMeld = MjMeldRecord(MjMeldType.MjMeldPeng, 27, listOf(27, 27, 27), fromSeat = 1)
        val hand = listOf(0, 1, 2, 12, 13, 14, 24, 25, 26, 8, 8)
        assertTrue(MjRuleManager.canHu(hand, listOf(pengMeld)))

        val evalPingHu = MjRuleManager.evaluateHu(
            handCardsWithWinTile = hand,
            melds = listOf(pengMeld),
            maxMultiplier = 32,
            isZiMo = false,
        )
        assertNotNull(evalPingHu)
        assertEquals(0, evalPingHu.totalFan)
        assertEquals(1, evalPingHu.finalMultiplier)
        assertEquals(listOf(MjFanType.MjFanPingHu), evalPingHu.fans.map { it.fanType })

        // 暗杠不破门前清：暗杠(+2) + 门前清(+1) + 自摸(+1) = 4 番 = 16 倍
        val anGangMeld = MjMeldRecord(MjMeldType.MjMeldAnGang, 27, listOf(27, 27, 27, 27), fromSeat = 0)
        val evalAnGang = MjRuleManager.evaluateHu(
            handCardsWithWinTile = hand,
            melds = listOf(anGangMeld),
            maxMultiplier = 32,
            isZiMo = true,
        )
        assertNotNull(evalAnGang)
        assertEquals(4, evalAnGang.totalFan)
        assertEquals(16, evalAnGang.finalMultiplier)
        val fanSet = evalAnGang.fans.map { it.fanType }.toSet()
        assertTrue(MjFanType.MjFanAnGang in fanSet)
        assertTrue(MjFanType.MjFanMenQing in fanSet)
        assertTrue(MjFanType.MjFanZiMo in fanSet)
    }

    @Test
    fun choosesOptimalDecompositionForAmbiguousHand() {
        // 22233344455588万：可拆为 3 顺子 + 1 刻子，也可拆为 4 刻子（碰碰胡+2），应自动选总番数更高的碰碰胡
        // 番型：清一色(+3) + 碰碰胡(+2) + 断幺九(+1) + 门前清(+1) = 7 番，封顶 64 倍
        val hand = listOf(1, 1, 1, 2, 2, 2, 3, 3, 3, 4, 4, 4, 7, 7)
        val eval = MjRuleManager.evaluateHu(
            handCardsWithWinTile = hand,
            melds = emptyList(),
            maxMultiplier = 64,
            isZiMo = false,
        )
        assertNotNull(eval)
        assertEquals(7, eval.totalFan)
        assertEquals(64, eval.finalMultiplier)
        val fanSet = eval.fans.map { it.fanType }.toSet()
        assertTrue(MjFanType.MjFanQingYiSe in fanSet)
        assertTrue(MjFanType.MjFanPengPengHu in fanSet)
        assertTrue(MjFanType.MjFanDuanYaoJiu in fanSet)
        assertTrue(MjFanType.MjFanMenQing in fanSet)
        assertFalse(MjFanType.MjFanHunYiSe in fanSet)
    }

    @Test
    fun evaluatesSevenPairsLuxurySevenPairsAndThirteenOrphans() {
        // 普通七对（不计门清）：11万 33万 55筒 77筒 22条 88条 东东 -> 2 番 = 4 倍
        val qiDuiHand = listOf(0, 0, 2, 2, 13, 13, 15, 15, 19, 19, 25, 25, 27, 27)
        val qiDuiEval = MjRuleManager.evaluateHu(qiDuiHand, emptyList(), maxMultiplier = 32, isZiMo = false)
        assertNotNull(qiDuiEval)
        assertEquals(2, qiDuiEval.totalFan)
        assertEquals(4, qiDuiEval.finalMultiplier)
        assertEquals(listOf(MjFanType.MjFanQiDui), qiDuiEval.fans.map { it.fanType })

        // 双豪华七对（2 组 4 张同牌 -> +4 番）+ 断幺九(+1) = 5 番 = 32 倍
        val luxuryHand = listOf(1, 1, 1, 1, 3, 3, 3, 3, 11, 11, 14, 14, 20, 20)
        val luxuryEval = MjRuleManager.evaluateHu(luxuryHand, emptyList(), maxMultiplier = 64, isZiMo = false)
        assertNotNull(luxuryEval)
        assertEquals(5, luxuryEval.totalFan)
        assertEquals(32, luxuryEval.finalMultiplier)
        val luxuryFans = luxuryEval.fans.map { it.fanType }.toSet()
        assertTrue(MjFanType.MjFanHaoHuaQiDui in luxuryFans)
        assertTrue(MjFanType.MjFanDuanYaoJiu in luxuryFans)
        assertFalse(MjFanType.MjFanQiDui in luxuryFans)
        assertFalse(MjFanType.MjFanMenQing in luxuryFans)

        // 十三幺（+4 番，不计门清）
        val orphanHand = listOf(0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33, 31)
        val orphanEval = MjRuleManager.evaluateHu(orphanHand, emptyList(), maxMultiplier = 128, isZiMo = false)
        assertNotNull(orphanEval)
        assertEquals(4, orphanEval.totalFan)
        assertEquals(16, orphanEval.finalMultiplier)
        assertEquals(listOf(MjFanType.MjFanShiSanYao), orphanEval.fans.map { it.fanType })
    }

    @Test
    fun evaluatesDragonsYiTiaoLongAndSpecialTimingFans() {
        // 大三元(+4) 替代箭刻与小三元 + 混一色(+2) + 碰碰胡(+2) + 门前清(+1) = 9 番，封顶 128 倍
        val daSanYuanHand = listOf(31, 31, 31, 32, 32, 32, 33, 33, 33, 0, 0, 0, 8, 8)
        val daEval = MjRuleManager.evaluateHu(daSanYuanHand, emptyList(), maxMultiplier = 128, isZiMo = false)
        assertNotNull(daEval)
        assertEquals(9, daEval.totalFan)
        assertEquals(128, daEval.finalMultiplier)
        val daFans = daEval.fans.map { it.fanType }.toSet()
        assertTrue(MjFanType.MjFanDaSanYuan in daFans)
        assertFalse(MjFanType.MjFanXiaoSanYuan in daFans)
        assertFalse(MjFanType.MjFanJianKe in daFans)

        // 小三元(+3) 替代箭刻 + 混一色(+2) + 明杠(+1) + 杠上开花(+1) + 自摸(+1) = 8 番
        val chiMeld = MjMeldRecord(MjMeldType.MjMeldChi, 0, listOf(0, 1, 2), fromSeat = 3)
        val zhiGangMeld = MjMeldRecord(MjMeldType.MjMeldZhiGang, 31, listOf(31, 31, 31, 31), fromSeat = 1)
        val xiaoHand = listOf(3, 4, 5, 32, 32, 32, 33, 33)
        val xiaoEval = MjRuleManager.evaluateHu(
            handCardsWithWinTile = xiaoHand,
            melds = listOf(chiMeld, zhiGangMeld),
            maxMultiplier = 128,
            isZiMo = true,
            isGangShangKaiHua = true,
        )
        assertNotNull(xiaoEval)
        val xiaoFans = xiaoEval.fans.map { it.fanType }.toSet()
        assertTrue(MjFanType.MjFanXiaoSanYuan in xiaoFans)
        assertTrue(MjFanType.MjFanHunYiSe in xiaoFans)
        assertTrue(MjFanType.MjFanMingGang in xiaoFans)
        assertTrue(MjFanType.MjFanGangShangKaiHua in xiaoFans)
        assertTrue(MjFanType.MjFanZiMo in xiaoFans)
        assertFalse(MjFanType.MjFanJianKe in xiaoFans)

        // 一条龙(+2) + 混一色(+2) + 箭刻(+1) + 门前清(+1) = 6 番 = 64 倍
        val longHand = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 31, 31, 31, 27, 27)
        val longEval = MjRuleManager.evaluateHu(
            handCardsWithWinTile = longHand,
            melds = emptyList(),
            maxMultiplier = 128,
            isZiMo = false,
        )
        assertNotNull(longEval)
        val longFans = longEval.fans.map { it.fanType }.toSet()
        assertTrue(MjFanType.MjFanYiTiaoLong in longFans)
        assertTrue(MjFanType.MjFanHunYiSe in longFans)
        assertTrue(MjFanType.MjFanJianKe in longFans)
        assertTrue(MjFanType.MjFanMenQing in longFans)
        assertEquals(6, longEval.totalFan)
        assertEquals(64, longEval.finalMultiplier)

        // 天胡(+4) 替代自摸与门清
        val tianHuHand = listOf(0, 1, 2, 12, 13, 14, 24, 25, 26, 27, 27, 27, 8, 8)
        val tianEval = MjRuleManager.evaluateHu(
            handCardsWithWinTile = tianHuHand,
            melds = emptyList(),
            maxMultiplier = 64,
            isZiMo = true,
            isTianHu = true,
        )
        assertNotNull(tianEval)
        assertEquals(4, tianEval.totalFan)
        assertEquals(listOf(MjFanType.MjFanTianHu), tianEval.fans.map { it.fanType })
    }

    @Test
    fun findsChiOptionsAndTingTilesCorrectly() {
        // 手持 2,3,5,6万，对 4万 有三种吃法：(2,3) / (3,5) / (5,6)
        val chiOptions = MjRuleManager.findChiOptions(listOf(1, 2, 4, 5, 27), targetTile = 3)
        assertEquals(listOf(1 to 2, 2 to 4, 4 to 5), chiOptions)
        // 字牌不可吃
        assertTrue(MjRuleManager.findChiOptions(listOf(27, 28, 29, 30), targetTile = 28).isEmpty())

        // 听牌校验：123万 456筒 789条 23万 东东 -> 听 1万(0) 与 4万(3)
        val tingHand = listOf(0, 1, 2, 12, 13, 14, 24, 25, 26, 1, 2, 27, 27)
        assertEquals(listOf(0, 3), MjRuleManager.findTingTiles(tingHand, emptyList()))
    }
}
