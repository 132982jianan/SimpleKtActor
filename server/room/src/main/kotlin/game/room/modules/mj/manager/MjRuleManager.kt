package game.room.modules.mj.manager

import game.common.service.IService
import game.proto.MjFanItem
import game.proto.MjFanType
import game.proto.MjMeldType
import game.room.modules.mj.model.MjHuEvalResult
import game.room.modules.mj.model.MjMeldRecord
import java.security.SecureRandom

/*
 功能：经典大众麻将纯函数规则引擎，负责 136 张牌编解码、三大胡牌骨架判定、多拆解最优 21 种番型算分、吃/碰/杠校验与合法听牌推导。
 */
object MjRuleManager : IService {
    const val TILE_TYPE_COUNT = 34
    const val TOTAL_TILES = 136
    const val COPIES_PER_TILE = 4

    private val thirteenOrphanTiles = intArrayOf(
        0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33,
    )
    private val secureRandom = SecureRandom()

    private data class HandMeld(
        val isTriplet: Boolean,
        val startTile: Int,
    )

    private data class StandardDecomp(
        val pairTile: Int,
        val handMelds: List<HandMeld>,
    )

    /*
     功能：生成 136 张无花牌标准麻将牌墙并执行 SecureRandom Fisher-Yates 洗牌。
     */
    fun createShuffledDeck(): List<Int> {
        // 1. 按 34 种牌每种 4 张填充 136 张标准无花麻将牌堆
        val deck = IntArray(TOTAL_TILES)
        var cursor = 0
        for (tileType in 0 until TILE_TYPE_COUNT) {
            for (copyIndex in 0 until COPIES_PER_TILE) {
                deck[cursor] = tileType
                cursor += 1
            }
        }
        // 2. 使用 SecureRandom 执行 Fisher-Yates 原地洗牌并返回列表
        for (swapIndex in TOTAL_TILES - 1 downTo 1) {
            val pickIndex = secureRandom.nextInt(swapIndex + 1)
            val tempTile = deck[swapIndex]
            deck[swapIndex] = deck[pickIndex]
            deck[pickIndex] = tempTile
        }
        return deck.toList()
    }

    /*
     功能：判断牌种编码是否合法（0..33）。
     */
    fun isValidTile(tileType: Int): Boolean {
        return tileType in 0 until TILE_TYPE_COUNT
    }

    /*
     功能：判断牌种是否为序数牌（万/筒/条，0..26）。
     */
    fun isNumberTile(tileType: Int): Boolean {
        return tileType in 0..26
    }

    /*
     功能：判断牌种是否为字牌（风牌或箭牌，27..33）。
     */
    fun isHonorTile(tileType: Int): Boolean {
        return tileType in 27..33
    }

    /*
     功能：判断牌种是否为幺九牌或字牌（1/9 序数牌或风箭牌）。
     */
    fun isTerminalOrHonor(tileType: Int): Boolean {
        if (tileType in 27..33) {
            return true
        }
        if (tileType in 0..26) {
            val mod = tileType % 9
            return mod == 0 || mod == 8
        }
        return false
    }

    /*
     功能：返回牌种所属花色编号（0=万 1=筒 2=条 3=风 4=箭）。
     */
    fun suitOf(tileType: Int): Int {
        // 1. 按牌种编码区间映射所属花色（0=万 1=筒 2=条 3=风 4=箭）
        return when {
            tileType in 0..8 -> {
                0
            }
            tileType in 9..17 -> {
                1
            }
            tileType in 18..26 -> {
                2
            }
            tileType in 27..30 -> {
                3
            }
            else -> {
                4
            }
        }
    }

    /*
     功能：枚举给定暗手牌对上家打出的目标牌所有合法吃牌组合（最多 3 种，按升序返回）。
     */
    fun findChiOptions(handCards: List<Int>, targetTile: Int): List<Pair<Int, Int>> {
        // 1. 仅序数牌允许吃牌，统计手牌张数与目标牌同花色位序
        if (!isNumberTile(targetTile)) {
            return emptyList()
        }
        val tileCounts = buildCounts(handCards)
        val rankIndex = targetTile % 9
        // 2. 依次检查左搭(t-2,t-1)、嵌搭(t-1,t+1)与右搭(t+1,t+2)三种合法顺子组合
        val options = ArrayList<Pair<Int, Int>>(3)
        if (rankIndex >= 2 && tileCounts[targetTile - 2] > 0 && tileCounts[targetTile - 1] > 0) {
            options.add((targetTile - 2) to (targetTile - 1))
        }
        if (rankIndex in 1..7 && tileCounts[targetTile - 1] > 0 && tileCounts[targetTile + 1] > 0) {
            options.add((targetTile - 1) to (targetTile + 1))
        }
        if (rankIndex <= 6 && tileCounts[targetTile + 1] > 0 && tileCounts[targetTile + 2] > 0) {
            options.add((targetTile + 1) to (targetTile + 2))
        }
        return options
    }

    /*
     功能：查询出牌期暗手牌中所有可暗杠的牌种（持有 4 张同牌，需满足牌墙余张 >= 1）。
     */
    fun findSelfAnGangTiles(handCards: List<Int>, wallRemainCount: Int): List<Int> {
        if (wallRemainCount <= 0) {
            return emptyList()
        }
        val tileCounts = buildCounts(handCards)
        val result = ArrayList<Int>(4)
        for (tileType in 0 until TILE_TYPE_COUNT) {
            if (tileCounts[tileType] == 4) {
                result.add(tileType)
            }
        }
        return result
    }

    /*
     功能：查询出牌期所有可补杠的牌种（已有明碰副露且暗手中持有第 4 张同牌，需满足牌墙余张 >= 1）。
     */
    fun findSelfBuGangTiles(
        handCards: List<Int>,
        melds: List<MjMeldRecord>,
        wallRemainCount: Int,
    ): List<Int> {
        // 1. 校验牌墙余张并统计暗手牌各牌种计数
        if (wallRemainCount <= 0) {
            return emptyList()
        }
        val tileCounts = buildCounts(handCards)
        // 2. 筛选暗手中持有第 4 张同牌的已有明碰副露并升序返回
        val result = ArrayList<Int>(4)
        for (meld in melds) {
            if (meld.meldType == MjMeldType.MjMeldPeng &&
                isValidTile(meld.targetTile) &&
                tileCounts[meld.targetTile] >= 1
            ) {
                result.add(meld.targetTile)
            }
        }
        result.sort()
        return result
    }

    /*
     功能：快速判断给定完整暗手牌（含待胡牌，共 3k+2 张）与副露是否满足任一合法胡牌骨架（标准胡 / 七对 / 十三幺）。
     */
    fun canHu(handCardsWithWinTile: List<Int>, melds: List<MjMeldRecord>): Boolean {
        // 1. 校验副露数与暗手牌张数满足 3k+2 约束并构建计数数组
        val expectedHandSize = (4 - melds.size) * 3 + 2
        if (melds.size > 4 || handCardsWithWinTile.size != expectedHandSize) {
            return false
        }
        val tileCounts = buildCounts(handCardsWithWinTile)
        // 2. 门清时先判特殊骨架（十三幺、七对），最后校验标准 4 面子 + 1 将牌拆解
        if (melds.isEmpty()) {
            if (isThirteenOrphans(tileCounts)) {
                return true
            }
            if (countSevenPairsFours(tileCounts) >= 0) {
                return true
            }
        }
        return canDecomposeStandard(tileCounts)
    }

    /*
     功能：枚举全部合法胡牌形态与面子拆法，计算经典大众麻将 21 种番型并选取总番数最大的最优评估结果。
     */
    fun evaluateHu(
        handCardsWithWinTile: List<Int>,
        melds: List<MjMeldRecord>,
        maxMultiplier: Int,
        isZiMo: Boolean,
        isGangShangKaiHua: Boolean = false,
        isQiangGangHu: Boolean = false,
        isHaiDiLaoYue: Boolean = false,
        isTianHu: Boolean = false,
        isDiHu: Boolean = false,
    ): MjHuEvalResult? {
        val expectedHandSize = (4 - melds.size) * 3 + 2
        if (melds.size > 4 || handCardsWithWinTile.size != expectedHandSize) {
            return null
        }
        val tileCounts = buildCounts(handCardsWithWinTile)
        val allTiles = collectAllTiles(handCardsWithWinTile, melds)
        val isMenQing = melds.none { it.meldType != MjMeldType.MjMeldAnGang }
        val isDuanYaoJiu = allTiles.all { !isTerminalOrHonor(it) }
        val mingGangCount = melds.count {
            it.meldType == MjMeldType.MjMeldZhiGang || it.meldType == MjMeldType.MjMeldBuGang
        }
        val anGangCount = melds.count { it.meldType == MjMeldType.MjMeldAnGang }
        val suitSet = HashSet<Int>(4)
        var hasHonor = false
        for (tile in allTiles) {
            if (isNumberTile(tile)) {
                suitSet.add(suitOf(tile))
            } else {
                hasHonor = true
            }
        }
        val isQingYiSe = suitSet.size == 1 && !hasHonor
        val isHunYiSe = suitSet.size == 1 && hasHonor

        var bestResult: MjHuEvalResult? = null

        // 1. 十三幺
        if (melds.isEmpty() && isThirteenOrphans(tileCounts)) {
            val candidate = buildEvalResult(
                maxMultiplier = maxMultiplier,
                fansBuilder = { fanList ->
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanShiSanYao, 4))
                    appendCommonTimingFans(
                        fanList = fanList,
                        isZiMo = isZiMo,
                        isGangShangKaiHua = isGangShangKaiHua,
                        isQiangGangHu = isQiangGangHu,
                        isHaiDiLaoYue = isHaiDiLaoYue,
                        isTianHu = isTianHu,
                        isDiHu = isDiHu,
                    )
                },
            )
            bestResult = pickBetterEval(bestResult, candidate)
        }

        // 2. 七对 / 豪华七对
        if (melds.isEmpty()) {
            val fourGroupCount = countSevenPairsFours(tileCounts)
            if (fourGroupCount >= 0) {
                val candidate = buildEvalResult(
                    maxMultiplier = maxMultiplier,
                    fansBuilder = { fanList ->
                        if (fourGroupCount == 0) {
                            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanQiDui, 2))
                        } else {
                            val haohuaFan = 3 + (fourGroupCount - 1)
                            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanHaoHuaQiDui, haohuaFan, fourGroupCount))
                        }
                        if (isQingYiSe) {
                            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanQingYiSe, 3))
                        } else if (isHunYiSe) {
                            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanHunYiSe, 2))
                        }
                        if (isDuanYaoJiu) {
                            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanDuanYaoJiu, 1))
                        }
                        appendCommonTimingFans(
                            fanList = fanList,
                            isZiMo = isZiMo,
                            isGangShangKaiHua = isGangShangKaiHua,
                            isQiangGangHu = isQiangGangHu,
                            isHaiDiLaoYue = isHaiDiLaoYue,
                            isTianHu = isTianHu,
                            isDiHu = isDiHu,
                        )
                    },
                )
                bestResult = pickBetterEval(bestResult, candidate)
            }
        }

        // 3. 标准 4 面子 + 1 将牌（枚举全部拆解方案取总番数最大）
        val allDecomps = enumerateStandardDecompositions(tileCounts)
        for (decomp in allDecomps) {
            val candidate = evaluateStandardDecomposition(
                decomp = decomp,
                melds = melds,
                maxMultiplier = maxMultiplier,
                isMenQing = isMenQing,
                isDuanYaoJiu = isDuanYaoJiu,
                mingGangCount = mingGangCount,
                anGangCount = anGangCount,
                isQingYiSe = isQingYiSe,
                isHunYiSe = isHunYiSe,
                isZiMo = isZiMo,
                isGangShangKaiHua = isGangShangKaiHua,
                isQiangGangHu = isQiangGangHu,
                isHaiDiLaoYue = isHaiDiLaoYue,
                isTianHu = isTianHu,
                isDiHu = isDiHu,
            )
            bestResult = pickBetterEval(bestResult, candidate)
        }

        return bestResult
    }

    /*
     功能：计算给定 3k+1 张暗手牌与副露当前所听的全部胡牌牌种列表（升序）。
     */
    fun findTingTiles(handCardsWithoutWinTile: List<Int>, melds: List<MjMeldRecord>): List<Int> {
        // 1. 校验暗手牌张数满足 3k+1 听牌态并构造试探手牌缓冲
        val expectedSize = (4 - melds.size) * 3 + 1
        if (handCardsWithoutWinTile.size != expectedSize) {
            return emptyList()
        }
        val result = ArrayList<Int>(16)
        val probeHand = ArrayList<Int>(expectedSize + 1)
        probeHand.addAll(handCardsWithoutWinTile)
        probeHand.add(0)
        // 2. 依次试探 34 种牌，收集所有能使手牌成胡的听牌牌种
        for (candidateTile in 0 until TILE_TYPE_COUNT) {
            probeHand[expectedSize] = candidateTile
            if (canHu(probeHand, melds)) {
                result.add(candidateTile)
            }
        }
        return result
    }

    /*
     功能：给定 3k+2 张暗手牌，推算打出每张候选牌后可听的牌种映射（仅用于纯规则计算与单元测试）。
     */
    fun findDiscard2TingTilesMap(
        handCards: List<Int>,
        melds: List<MjMeldRecord>,
    ): Map<Int, List<Int>> {
        // 1. 校验暗手牌为 3k+2 待出牌状态并提取去重有序候选打牌列表
        val expectedSize = (4 - melds.size) * 3 + 2
        if (handCards.size != expectedSize) {
            return emptyMap()
        }
        val discard2TingTilesMap = LinkedHashMap<Int, List<Int>>()
        val distinctCards = handCards.distinct().sorted()
        // 2. 逐张模拟打出候选牌并求余牌听牌集合，非空时写入映射表
        for (discardTile in distinctCards) {
            val remainHand = ArrayList<Int>(handCards.size - 1)
            var removed = false
            for (tile in handCards) {
                if (!removed && tile == discardTile) {
                    removed = true
                } else {
                    remainHand.add(tile)
                }
            }
            val tingList = findTingTiles(remainHand, melds)
            if (tingList.isNotEmpty()) {
                discard2TingTilesMap[discardTile] = tingList
            }
        }
        return discard2TingTilesMap
    }

    private fun evaluateStandardDecomposition(
        decomp: StandardDecomp,
        melds: List<MjMeldRecord>,
        maxMultiplier: Int,
        isMenQing: Boolean,
        isDuanYaoJiu: Boolean,
        mingGangCount: Int,
        anGangCount: Int,
        isQingYiSe: Boolean,
        isHunYiSe: Boolean,
        isZiMo: Boolean,
        isGangShangKaiHua: Boolean,
        isQiangGangHu: Boolean,
        isHaiDiLaoYue: Boolean,
        isTianHu: Boolean,
        isDiHu: Boolean,
    ): MjHuEvalResult {
        // 1. 汇总暗手面子与明副露中的顺子起点及箭牌刻子集合
        val sequenceStarts = HashSet<Int>(4)
        var hasAnySequence = false
        val dragonTripletTiles = HashSet<Int>(3)

        for (handMeld in decomp.handMelds) {
            if (handMeld.isTriplet) {
                if (handMeld.startTile in 31..33) {
                    dragonTripletTiles.add(handMeld.startTile)
                }
            } else {
                hasAnySequence = true
                sequenceStarts.add(handMeld.startTile)
            }
        }
        for (meld in melds) {
            if (meld.meldType == MjMeldType.MjMeldChi) {
                hasAnySequence = true
                val minTile = meld.tiles.minOrNull()
                if (minTile != null) {
                    sequenceStarts.add(minTile)
                }
            } else {
                if (meld.targetTile in 31..33) {
                    dragonTripletTiles.add(meld.targetTile)
                }
            }
        }

        // 2. 判定碰碰胡、一条龙与三元结构，汇总基础番型与时机番并计算最终倍率
        val isPengPengHu = !hasAnySequence
        val isYiTiaoLong = hasYiTiaoLong(sequenceStarts)
        val dragonTripletCount = dragonTripletTiles.size
        val isDragonPair = decomp.pairTile in 31..33

        return buildEvalResult(
            maxMultiplier = maxMultiplier,
            fansBuilder = { fanList ->
                if (dragonTripletCount == 3) {
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanDaSanYuan, 4))
                } else if (dragonTripletCount == 2 && isDragonPair) {
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanXiaoSanYuan, 3))
                } else if (dragonTripletCount >= 1) {
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanJianKe, dragonTripletCount, dragonTripletCount))
                }

                if (isQingYiSe) {
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanQingYiSe, 3))
                } else if (isHunYiSe) {
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanHunYiSe, 2))
                }

                if (isPengPengHu) {
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanPengPengHu, 2))
                }
                if (isYiTiaoLong) {
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanYiTiaoLong, 2))
                }
                if (isDuanYaoJiu) {
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanDuanYaoJiu, 1))
                }
                if (mingGangCount > 0) {
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanMingGang, mingGangCount, mingGangCount))
                }
                if (anGangCount > 0) {
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanAnGang, anGangCount * 2, anGangCount))
                }

                val skipMenQing = isTianHu || (isDiHu && isZiMo)
                if (isMenQing && !skipMenQing) {
                    fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanMenQing, 1))
                }

                appendCommonTimingFans(
                    fanList = fanList,
                    isZiMo = isZiMo,
                    isGangShangKaiHua = isGangShangKaiHua,
                    isQiangGangHu = isQiangGangHu,
                    isHaiDiLaoYue = isHaiDiLaoYue,
                    isTianHu = isTianHu,
                    isDiHu = isDiHu,
                )
            },
        )
    }

    private fun appendCommonTimingFans(
        fanList: MutableList<MjFanItem>,
        isZiMo: Boolean,
        isGangShangKaiHua: Boolean,
        isQiangGangHu: Boolean,
        isHaiDiLaoYue: Boolean,
        isTianHu: Boolean,
        isDiHu: Boolean,
    ) {
        // 1. 追加天胡、地胡等首巡大番
        if (isTianHu) {
            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanTianHu, 4))
        }
        if (isDiHu) {
            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanDiHu, 4))
        }
        // 2. 追加自摸、杠上开花、抢杠胡与海底捞月等通用时机番
        if (isZiMo && !isTianHu) {
            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanZiMo, 1))
        }
        if (isGangShangKaiHua) {
            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanGangShangKaiHua, 1))
        }
        if (isQiangGangHu) {
            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanQiangGangHu, 1))
        }
        if (isHaiDiLaoYue) {
            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanHaiDiLaoYue, 1))
        }
    }

    private fun buildEvalResult(
        maxMultiplier: Int,
        fansBuilder: (MutableList<MjFanItem>) -> Unit,
    ): MjHuEvalResult {
        // 1. 收集番型列表并统计总番数，0 番时兜底标记平胡
        val fanList = ArrayList<MjFanItem>(8)
        fansBuilder(fanList)
        val totalFan = fanList.sumOf { it.fanCount }
        if (totalFan == 0) {
            fanList.clear()
            fanList.add(MjHuEvalResult.buildFanItem(MjFanType.MjFanPingHu, 0))
        }
        // 2. 按 2^totalFan 计算倍率并受场次封顶倍率约束
        val clampedFan = totalFan.coerceAtMost(15)
        val rawMultiplier = 1 shl clampedFan
        val finalMultiplier = minOf(rawMultiplier, maxMultiplier.coerceAtLeast(1))
        return MjHuEvalResult(
            fans = fanList,
            totalFan = totalFan,
            finalMultiplier = finalMultiplier,
        )
    }

    private fun pickBetterEval(current: MjHuEvalResult?, candidate: MjHuEvalResult): MjHuEvalResult {
        if (current == null) {
            return candidate
        }
        if (candidate.totalFan > current.totalFan) {
            return candidate
        }
        if (candidate.totalFan == current.totalFan && candidate.fans.size > current.fans.size) {
            return candidate
        }
        return current
    }

    private fun hasYiTiaoLong(sequenceStarts: Set<Int>): Boolean {
        for (suit in 0..2) {
            val base = suit * 9
            if (base in sequenceStarts && (base + 3) in sequenceStarts && (base + 6) in sequenceStarts) {
                return true
            }
        }
        return false
    }

    private fun buildCounts(tiles: List<Int>): IntArray {
        val tileCounts = IntArray(TILE_TYPE_COUNT)
        for (tile in tiles) {
            if (tile in 0 until TILE_TYPE_COUNT) {
                tileCounts[tile] += 1
            }
        }
        return tileCounts
    }

    private fun collectAllTiles(handCards: List<Int>, melds: List<MjMeldRecord>): List<Int> {
        val allTiles = ArrayList<Int>(handCards.size + melds.size * 4)
        allTiles.addAll(handCards)
        for (meld in melds) {
            allTiles.addAll(meld.tiles)
        }
        return allTiles
    }

    private fun isThirteenOrphans(tileCounts: IntArray): Boolean {
        // 1. 校验暗手总张数恰好为 14 张
        var total = 0
        for (tileType in 0 until TILE_TYPE_COUNT) {
            total += tileCounts[tileType]
        }
        if (total != 14) {
            return false
        }
        // 2. 校验 13 种幺九与字牌各自至少 1 张且其总张数占满 14 张
        var orphanSum = 0
        for (orphanTile in thirteenOrphanTiles) {
            if (tileCounts[orphanTile] < 1) {
                return false
            }
            orphanSum += tileCounts[orphanTile]
        }
        return orphanSum == 14
    }

    private fun countSevenPairsFours(tileCounts: IntArray): Int {
        // 1. 遍历 34 种牌校验无奇数张数并统计 4 张同牌组数
        var total = 0
        var fourGroupCount = 0
        for (tileType in 0 until TILE_TYPE_COUNT) {
            val count = tileCounts[tileType]
            if (count == 1 || count == 3) {
                return -1
            }
            if (count == 4) {
                fourGroupCount += 1
            }
            total += count
        }
        // 2. 总张数为 14 时返回四张组数（用于区分普通七对与豪华七对），否则返回 -1
        return if (total == 14) {
            fourGroupCount
        } else {
            -1
        }
    }

    private fun canDecomposeStandard(tileCounts: IntArray): Boolean {
        // 1. 枚举所有数量 >= 2 的候选将牌并回溯扣除
        for (pairTile in 0 until TILE_TYPE_COUNT) {
            if (tileCounts[pairTile] < 2) {
                continue
            }
            // 2. 验证扣除将牌后余牌能否全部拆成刻子与顺子，成功立即返回
            tileCounts[pairTile] -= 2
            val ok = canDecomposeAllSuits(tileCounts)
            tileCounts[pairTile] += 2
            if (ok) {
                return true
            }
        }
        return false
    }

    private fun canDecomposeAllSuits(tileCounts: IntArray): Boolean {
        // 1. 校验全部字牌张数只能为 0 或 3（字牌不可成顺）
        for (honorTile in 27..33) {
            val count = tileCounts[honorTile]
            if (count != 0 && count != 3) {
                return false
            }
        }
        // 2. 逐花色校验万/筒/条总张数为 3 的倍数且可完全拆分为面子
        for (suit in 0..2) {
            val base = suit * 9
            var suitTotal = 0
            for (offset in 0..8) {
                suitTotal += tileCounts[base + offset]
            }
            if (suitTotal % 3 != 0) {
                return false
            }
            if (suitTotal > 0 && !canDecomposeSuit(tileCounts, base, base + 8)) {
                return false
            }
        }
        return true
    }

    private fun canDecomposeSuit(tileCounts: IntArray, startIdx: Int, endIdx: Int): Boolean {
        // 1. 定位当前花色首个非零牌张，全部消空即拆解成功
        var firstIdx = -1
        for (idx in startIdx..endIdx) {
            if (tileCounts[idx] > 0) {
                firstIdx = idx
                break
            }
        }
        if (firstIdx < 0) {
            return true
        }
        // 2. 依次回溯尝试以首张构成刻子或顺子，任一分支可消空则返回 true
        if (tileCounts[firstIdx] >= 3) {
            tileCounts[firstIdx] -= 3
            val ok = canDecomposeSuit(tileCounts, firstIdx, endIdx)
            tileCounts[firstIdx] += 3
            if (ok) {
                return true
            }
        }
        if (firstIdx + 2 <= endIdx && tileCounts[firstIdx + 1] > 0 && tileCounts[firstIdx + 2] > 0) {
            tileCounts[firstIdx] -= 1
            tileCounts[firstIdx + 1] -= 1
            tileCounts[firstIdx + 2] -= 1
            val ok = canDecomposeSuit(tileCounts, firstIdx, endIdx)
            tileCounts[firstIdx] += 1
            tileCounts[firstIdx + 1] += 1
            tileCounts[firstIdx + 2] += 1
            if (ok) {
                return true
            }
        }
        return false
    }

    private fun enumerateStandardDecompositions(tileCounts: IntArray): List<StandardDecomp> {
        // 1. 枚举每种可作将牌的牌种，先提取并校验字牌刻子
        val results = ArrayList<StandardDecomp>(8)
        for (pairTile in 0 until TILE_TYPE_COUNT) {
            if (tileCounts[pairTile] < 2) {
                continue
            }
            tileCounts[pairTile] -= 2
            val honorMelds = ArrayList<HandMeld>(4)
            var honorOk = true
            for (honorTile in 27..33) {
                val count = tileCounts[honorTile]
                if (count == 3) {
                    honorMelds.add(HandMeld(isTriplet = true, startTile = honorTile))
                } else if (count != 0) {
                    honorOk = false
                    break
                }
            }
            // 2. 分别收集万/筒/条三花色的全部合法面子拆法并做笛卡尔积合并结果
            if (honorOk) {
                val suitDecomps = ArrayList<List<List<HandMeld>>>(3)
                var allSuitsOk = true
                for (suit in 0..2) {
                    val base = suit * 9
                    var suitTotal = 0
                    for (offset in 0..8) {
                        suitTotal += tileCounts[base + offset]
                    }
                    if (suitTotal % 3 != 0) {
                        allSuitsOk = false
                        break
                    }
                    if (suitTotal == 0) {
                        suitDecomps.add(listOf(emptyList()))
                    } else {
                        val collected = ArrayList<List<HandMeld>>(4)
                        collectSuitDecompositions(tileCounts, base, base + 8, ArrayList(4), collected)
                        if (collected.isEmpty()) {
                            allSuitsOk = false
                            break
                        }
                        suitDecomps.add(collected)
                    }
                }
                if (allSuitsOk) {
                    for (suit0 in suitDecomps[0]) {
                        for (suit1 in suitDecomps[1]) {
                            for (suit2 in suitDecomps[2]) {
                                val combined = ArrayList<HandMeld>(4)
                                combined.addAll(suit0)
                                combined.addAll(suit1)
                                combined.addAll(suit2)
                                combined.addAll(honorMelds)
                                results.add(StandardDecomp(pairTile = pairTile, handMelds = combined))
                            }
                        }
                    }
                }
            }
            tileCounts[pairTile] += 2
        }
        return results
    }

    private fun collectSuitDecompositions(
        tileCounts: IntArray,
        startIdx: Int,
        endIdx: Int,
        currentMelds: MutableList<HandMeld>,
        output: MutableList<List<HandMeld>>,
    ) {
        // 1. 查找当前花色首个非零牌，若已全部消空则收集一组完整拆法
        var firstIdx = -1
        for (idx in startIdx..endIdx) {
            if (tileCounts[idx] > 0) {
                firstIdx = idx
                break
            }
        }
        if (firstIdx < 0) {
            output.add(currentMelds.toList())
            return
        }
        // 2. 分别尝试以首张拆刻子与拆顺子并递归枚举所有可能拆解分支
        if (tileCounts[firstIdx] >= 3) {
            tileCounts[firstIdx] -= 3
            currentMelds.add(HandMeld(isTriplet = true, startTile = firstIdx))
            collectSuitDecompositions(tileCounts, firstIdx, endIdx, currentMelds, output)
            currentMelds.removeAt(currentMelds.size - 1)
            tileCounts[firstIdx] += 3
        }
        if (firstIdx + 2 <= endIdx && tileCounts[firstIdx + 1] > 0 && tileCounts[firstIdx + 2] > 0) {
            tileCounts[firstIdx] -= 1
            tileCounts[firstIdx + 1] -= 1
            tileCounts[firstIdx + 2] -= 1
            currentMelds.add(HandMeld(isTriplet = false, startTile = firstIdx))
            collectSuitDecompositions(tileCounts, firstIdx, endIdx, currentMelds, output)
            currentMelds.removeAt(currentMelds.size - 1)
            tileCounts[firstIdx] += 1
            tileCounts[firstIdx + 1] += 1
            tileCounts[firstIdx + 2] += 1
        }
    }
}
