package game.room.modules.ddz.manager

import game.common.service.IService
import game.proto.DdzPatternType
import game.room.modules.ddz.model.DdzPlayPattern

/*
 功能：斗地主 54 张牌纯函数编解码、14 种标准牌型识别、比牌规则与智能提示引擎。
 */
object DdzCardRuleManager : IService {
    const val TOTAL_CARDS = 54
    const val SMALL_JOKER = 52
    const val BIG_JOKER = 53
    const val RANK_2 = 12
    const val RANK_SMALL_JOKER = 13
    const val RANK_BIG_JOKER = 14
    const val MAX_CHAIN_RANK = 11 // A

    /*
     功能：计算单张扑克牌编码（0..53）的斗地主点数等级（0=3 .. 11=A, 12=2, 13=小王, 14=大王）。
     */
    fun cardRank(cardId: Int): Int {
        return when (cardId) {
            SMALL_JOKER -> {
                RANK_SMALL_JOKER
            }
            BIG_JOKER -> {
                RANK_BIG_JOKER
            }
            else -> {
                cardId / 4
            }
        }
    }

    /*
     功能：校验牌列表是否全部在 0..53 合法范围内且无重复。
     */
    fun isValidCardList(cards: List<Int>): Boolean {
        if (cards.isEmpty()) {
            return false
        }
        val seen = HashSet<Int>(cards.size)
        for (cardId in cards) {
            if (cardId !in 0 until TOTAL_CARDS || !seen.add(cardId)) {
                return false
            }
        }
        return true
    }

    /*
     功能：校验玩家手牌是否包含待打出的全部牌且无重复。
     */
    fun containsAllCards(handCards: List<Int>, playCards: List<Int>): Boolean {
        if (!isValidCardList(playCards)) {
            return false
        }
        val handCardSet = handCards.toHashSet()
        for (cardId in playCards) {
            if (cardId !in handCardSet) {
                return false
            }
        }
        return true
    }

    /*
     功能：按牌面从大到小排序手牌（大王 -> 小王 -> 2 -> A -> ... -> 3）。
     */
    fun sortCardsDescending(cards: Collection<Int>): List<Int> {
        return cards.sortedDescending()
    }

    /*
     功能：识别一组牌的所有合法牌型解释（按标准优先级排序），用于处理飞机带翅膀等歧义拆牌。
     */
    fun identifyAllPatterns(rawCards: List<Int>): List<DdzPlayPattern> {
        if (!isValidCardList(rawCards)) {
            return emptyList()
        }
        val sortedCards = sortCardsDescending(rawCards)
        val size = sortedCards.size
        val rank2CardsMap = LinkedHashMap<Int, MutableList<Int>>()
        for (cardId in sortedCards) {
            val rank = cardRank(cardId)
            rank2CardsMap.computeIfAbsent(rank) { mutableListOf() }.add(cardId)
        }
        val rankCountMap = rank2CardsMap.mapValues { it.value.size }
        val distinctRanksAscending = rankCountMap.keys.sorted()
        val results = mutableListOf<DdzPlayPattern>()

        // 1. 火箭（王炸）
        if (size == 2 && rankCountMap.containsKey(RANK_SMALL_JOKER) && rankCountMap.containsKey(RANK_BIG_JOKER)) {
            results.add(DdzPlayPattern(DdzPatternType.DdzPatternRocket, RANK_BIG_JOKER, 1, sortedCards))
            return results
        }

        // 2. 单张
        if (size == 1) {
            results.add(DdzPlayPattern(DdzPatternType.DdzPatternSingle, distinctRanksAscending[0], 1, sortedCards))
            return results
        }

        // 3. 对子
        if (size == 2 && rankCountMap.size == 1) {
            results.add(DdzPlayPattern(DdzPatternType.DdzPatternPair, distinctRanksAscending[0], 1, sortedCards))
            return results
        }

        // 4. 三不带
        if (size == 3 && rankCountMap.size == 1) {
            results.add(DdzPlayPattern(DdzPatternType.DdzPatternTriple, distinctRanksAscending[0], 1, sortedCards))
            return results
        }

        // 5. 炸弹
        if (size == 4 && rankCountMap.size == 1) {
            results.add(DdzPlayPattern(DdzPatternType.DdzPatternBomb, distinctRanksAscending[0], 1, sortedCards))
            return results
        }

        // 6. 三带一
        if (size == 4 && rankCountMap.size == 2) {
            val tripleRank = distinctRanksAscending.firstOrNull { rankCountMap[it] == 3 }
            if (tripleRank != null) {
                results.add(DdzPlayPattern(DdzPatternType.DdzPatternTripleWithOne, tripleRank, 1, orderByCore(sortedCards, setOf(tripleRank))))
            }
        }

        // 7. 三带二
        if (size == 5 && rankCountMap.size == 2) {
            val tripleRank = distinctRanksAscending.firstOrNull { rankCountMap[it] == 3 }
            val pairRank = distinctRanksAscending.firstOrNull { rankCountMap[it] == 2 }
            if (tripleRank != null && pairRank != null) {
                results.add(DdzPlayPattern(DdzPatternType.DdzPatternTripleWithPair, tripleRank, 1, orderByCore(sortedCards, setOf(tripleRank))))
            }
        }

        // 8. 单顺（>= 5 张连续单牌，最高到 A）
        if (size >= 5 && rankCountMap.size == size && distinctRanksAscending.last() <= MAX_CHAIN_RANK) {
            if (isConsecutive(distinctRanksAscending)) {
                results.add(DdzPlayPattern(DdzPatternType.DdzPatternStraight, distinctRanksAscending.first(), size, sortedCards))
            }
        }

        // 9. 连对（>= 3 组连续对子，最高到 A）
        if (size >= 6 && size % 2 == 0) {
            val pairGroups = size / 2
            if (rankCountMap.size == pairGroups &&
                distinctRanksAscending.last() <= MAX_CHAIN_RANK &&
                rankCountMap.values.all { it == 2 } &&
                isConsecutive(distinctRanksAscending)
            ) {
                results.add(DdzPlayPattern(DdzPatternType.DdzPatternDoubleStraight, distinctRanksAscending.first(), pairGroups, sortedCards))
            }
        }

        // 10. 飞机不带（>= 2 组连续三张，最高到 A）
        if (size >= 6 && size % 3 == 0) {
            val tripleGroups = size / 3
            if (rankCountMap.size == tripleGroups &&
                distinctRanksAscending.last() <= MAX_CHAIN_RANK &&
                rankCountMap.values.all { it == 3 } &&
                isConsecutive(distinctRanksAscending)
            ) {
                results.add(DdzPlayPattern(DdzPatternType.DdzPatternAirplane, distinctRanksAscending.first(), tripleGroups, sortedCards))
            }
        }

        // 11. 飞机带对（总张数 5 * k, k >= 2）
        if (size >= 10 && size % 5 == 0) {
            val chainLength = size / 5
            val bestPairPlaneStart = findHighestValidChainStart(rankCountMap, chainLength, requirePairsLeft = true)
            if (bestPairPlaneStart != null) {
                val coreRanks = (bestPairPlaneStart until bestPairPlaneStart + chainLength).toSet()
                results.add(
                    DdzPlayPattern(
                        DdzPatternType.DdzPatternAirplaneWithPair,
                        bestPairPlaneStart,
                        chainLength,
                        orderByCore(sortedCards, coreRanks),
                    ),
                )
            }
        }

        // 12. 四带二对（总张数 8）
        if (size == 8) {
            val fourRank = findFourWithTwoPairRank(rankCountMap)
            if (fourRank != null) {
                results.add(DdzPlayPattern(DdzPatternType.DdzPatternFourWithTwoPair, fourRank, 1, orderByCore(sortedCards, setOf(fourRank))))
            }
        }

        // 13. 飞机带单（总张数 4 * k, k >= 2）
        if (size >= 8 && size % 4 == 0) {
            val chainLength = size / 4
            val bestSinglePlaneStart = findHighestValidChainStart(rankCountMap, chainLength, requirePairsLeft = false)
            if (bestSinglePlaneStart != null) {
                val coreRanks = (bestSinglePlaneStart until bestSinglePlaneStart + chainLength).toSet()
                results.add(
                    DdzPlayPattern(
                        DdzPatternType.DdzPatternAirplaneWithSingle,
                        bestSinglePlaneStart,
                        chainLength,
                        orderByCore(sortedCards, coreRanks),
                    ),
                )
            }
        }

        // 14. 四带二单（总张数 6）
        if (size == 6) {
            val fourRank = distinctRanksAscending.lastOrNull { rankCountMap[it] == 4 }
            if (fourRank != null) {
                results.add(DdzPlayPattern(DdzPatternType.DdzPatternFourWithTwoSingle, fourRank, 1, orderByCore(sortedCards, setOf(fourRank))))
            }
        }

        return results
    }

    /*
     功能：根据桌面上一手牌型解析当前出牌；首出返回最高优先级牌型，跟牌优先匹配能压过上家的牌型。
     */
    fun identifyForContext(rawCards: List<Int>, lastPattern: DdzPlayPattern?): DdzPlayPattern? {
        // 1. 枚举该手牌的所有合法牌型解释，自由首出时直接返回最高优先级牌型
        val candidates = identifyAllPatterns(rawCards)
        if (candidates.isEmpty()) {
            return null
        }
        if (lastPattern == null) {
            return candidates.first()
        }
        // 2. 跟牌场景优先返回能够压制上家牌型的候选解释，否则兜底返回首个牌型
        for (candidate in candidates) {
            if (canBeat(candidate, lastPattern)) {
                return candidate
            }
        }
        return candidates.first()
    }

    /*
     功能：判断新牌型是否可以压制桌面上一手牌型。
     */
    fun canBeat(current: DdzPlayPattern, last: DdzPlayPattern): Boolean {
        // 1. 处理非法牌型与火箭（王炸）的绝对压制优先级
        if (current.patternType == DdzPatternType.DdzPatternNone) {
            return false
        }
        if (current.patternType == DdzPatternType.DdzPatternRocket) {
            return true
        }
        if (last.patternType == DdzPatternType.DdzPatternRocket) {
            return false
        }
        // 2. 处理炸弹对普通牌型及同类炸弹的压制比较
        if (current.patternType == DdzPatternType.DdzPatternBomb) {
            if (last.patternType != DdzPatternType.DdzPatternBomb) {
                return true
            }
            return current.mainRank > last.mainRank
        }
        if (last.patternType == DdzPatternType.DdzPatternBomb) {
            return false
        }
        // 3. 普通牌型要求类型、连段长度与总张数完全一致且核心点数更大
        return current.patternType == last.patternType &&
            current.chainLength == last.chainLength &&
            current.cards.size == last.cards.size &&
            current.mainRank > last.mainRank
    }

    /*
     功能：在给定手牌中找出所有可压过上家（或首出推荐）的候选出牌列表（普通牌型优先从小到大，其次炸弹与火箭）。
     */
    fun findBeatCandidates(handCards: List<Int>, lastPattern: DdzPlayPattern?): List<List<Int>> {
        // 1. 校验手牌并构建点数升序索引；自由首出返回最小单牌，面对王炸直接无解
        if (handCards.isEmpty()) {
            return emptyList()
        }
        val rank2CardsAscending = buildRankMapAscending(handCards)
        if (lastPattern == null) {
            val minCard = handCards.minOrNull() ?: return emptyList()
            return listOf(listOf(minCard))
        }
        if (lastPattern.patternType == DdzPatternType.DdzPatternRocket) {
            return emptyList()
        }

        // 2. 按上家牌型收集所有点数更大的同牌型压制候选
        val candidates = mutableListOf<List<Int>>()
        when (lastPattern.patternType) {
            DdzPatternType.DdzPatternSingle -> {
                collectSingles(rank2CardsAscending, lastPattern.mainRank, candidates)
            }
            DdzPatternType.DdzPatternPair -> {
                collectPairs(rank2CardsAscending, lastPattern.mainRank, candidates)
            }
            DdzPatternType.DdzPatternTriple -> {
                collectTriples(rank2CardsAscending, lastPattern.mainRank, candidates)
            }
            DdzPatternType.DdzPatternTripleWithOne -> {
                collectTripleWithOne(rank2CardsAscending, lastPattern.mainRank, candidates)
            }
            DdzPatternType.DdzPatternTripleWithPair -> {
                collectTripleWithPair(rank2CardsAscending, lastPattern.mainRank, candidates)
            }
            DdzPatternType.DdzPatternStraight -> {
                collectChains(rank2CardsAscending, lastPattern.mainRank, lastPattern.chainLength, 1, candidates)
            }
            DdzPatternType.DdzPatternDoubleStraight -> {
                collectChains(rank2CardsAscending, lastPattern.mainRank, lastPattern.chainLength, 2, candidates)
            }
            DdzPatternType.DdzPatternAirplane -> {
                collectChains(rank2CardsAscending, lastPattern.mainRank, lastPattern.chainLength, 3, candidates)
            }
            DdzPatternType.DdzPatternAirplaneWithSingle -> {
                collectAirplaneWithSingle(rank2CardsAscending, lastPattern.mainRank, lastPattern.chainLength, candidates)
            }
            DdzPatternType.DdzPatternAirplaneWithPair -> {
                collectAirplaneWithPair(rank2CardsAscending, lastPattern.mainRank, lastPattern.chainLength, candidates)
            }
            DdzPatternType.DdzPatternFourWithTwoSingle -> {
                collectFourWithTwoSingle(rank2CardsAscending, lastPattern.mainRank, candidates)
            }
            DdzPatternType.DdzPatternFourWithTwoPair -> {
                collectFourWithTwoPair(rank2CardsAscending, lastPattern.mainRank, candidates)
            }
            DdzPatternType.DdzPatternBomb -> {
                collectBombs(rank2CardsAscending, lastPattern.mainRank, candidates)
            }
            else -> {
                // 不处理非法牌型
            }
        }

        // 3. 补充可跨牌型压制的炸弹与火箭候选
        if (lastPattern.patternType != DdzPatternType.DdzPatternBomb) {
            collectBombs(rank2CardsAscending, -1, candidates)
        }
        if (rank2CardsAscending.containsKey(RANK_SMALL_JOKER) && rank2CardsAscending.containsKey(RANK_BIG_JOKER)) {
            candidates.add(listOf(BIG_JOKER, SMALL_JOKER))
        }
        return candidates
    }

    private fun isConsecutive(sortedRanksAscending: List<Int>): Boolean {
        for (index in 1 until sortedRanksAscending.size) {
            if (sortedRanksAscending[index] != sortedRanksAscending[index - 1] + 1) {
                return false
            }
        }
        return true
    }

    private fun findHighestValidChainStart(
        rankCountMap: Map<Int, Int>,
        chainLength: Int,
        requirePairsLeft: Boolean,
    ): Int? {
        // 1. 枚举所有合法起始点数，检查连续 chainLength 个点数是否均至少有 3 张
        var bestStart: Int? = null
        for (start in 0..(MAX_CHAIN_RANK - chainLength + 1)) {
            var allHaveTriple = true
            for (rank in start until start + chainLength) {
                if ((rankCountMap[rank] ?: 0) < 3) {
                    allHaveTriple = false
                    break
                }
            }
            if (!allHaveTriple) {
                continue
            }
            // 2. 若为飞机带对，额外校验扣除三张主体后剩余各点数张数均为偶数
            if (requirePairsLeft) {
                var allLeftEven = true
                for ((rank, count) in rankCountMap) {
                    val leftCount = if (rank in start until start + chainLength) {
                        count - 3
                    } else {
                        count
                    }
                    if (leftCount % 2 != 0) {
                        allLeftEven = false
                        break
                    }
                }
                if (!allLeftEven) {
                    continue
                }
            }
            bestStart = start
        }
        return bestStart
    }

    private fun findFourWithTwoPairRank(rankCountMap: Map<Int, Int>): Int? {
        // 1. 遍历点数表筛选数量为 4 的候选主牌点数
        var bestRank: Int? = null
        for ((rank, count) in rankCountMap) {
            if (count != 4) {
                continue
            }
            // 2. 校验其余点数的张数全部为偶数以构成两对，并保留最高主牌点数
            var validPairs = true
            for ((otherRank, otherCount) in rankCountMap) {
                if (otherRank == rank) {
                    continue
                }
                if (otherCount % 2 != 0) {
                    validPairs = false
                    break
                }
            }
            if (validPairs && (bestRank == null || rank > bestRank)) {
                bestRank = rank
            }
        }
        return bestRank
    }

    private fun orderByCore(sortedCardsDescending: List<Int>, coreRanks: Set<Int>): List<Int> {
        val coreCards = mutableListOf<Int>()
        val wingCards = mutableListOf<Int>()
        for (cardId in sortedCardsDescending) {
            if (cardRank(cardId) in coreRanks) {
                coreCards.add(cardId)
            } else {
                wingCards.add(cardId)
            }
        }
        return coreCards + wingCards
    }

    private fun buildRankMapAscending(handCards: List<Int>): LinkedHashMap<Int, List<Int>> {
        val groupedRankMap = HashMap<Int, MutableList<Int>>()
        for (cardId in handCards) {
            groupedRankMap.computeIfAbsent(cardRank(cardId)) { mutableListOf() }.add(cardId)
        }
        val orderedMap = LinkedHashMap<Int, List<Int>>()
        for (rank in groupedRankMap.keys.sorted()) {
            orderedMap[rank] = groupedRankMap.getValue(rank).sortedDescending()
        }
        return orderedMap
    }

    private fun collectSingles(rankMap: Map<Int, List<Int>>, minRank: Int, candidates: MutableList<List<Int>>) {
        for (preferredCount in listOf(1, 2, 3)) {
            for ((rank, cards) in rankMap) {
                if (rank > minRank && cards.size == preferredCount) {
                    candidates.add(listOf(cards.last()))
                }
            }
        }
    }

    private fun collectPairs(rankMap: Map<Int, List<Int>>, minRank: Int, candidates: MutableList<List<Int>>) {
        for (preferredCount in listOf(2, 3)) {
            for ((rank, cards) in rankMap) {
                if (rank > minRank && cards.size == preferredCount) {
                    candidates.add(cards.take(2))
                }
            }
        }
    }

    private fun collectTriples(rankMap: Map<Int, List<Int>>, minRank: Int, candidates: MutableList<List<Int>>) {
        for ((rank, cards) in rankMap) {
            if (rank > minRank && cards.size == 3) {
                candidates.add(cards.take(3))
            }
        }
    }

    private fun collectTripleWithOne(rankMap: Map<Int, List<Int>>, minRank: Int, candidates: MutableList<List<Int>>) {
        for ((rank, cards) in rankMap) {
            if (rank <= minRank || cards.size < 3) {
                continue
            }
            val wing = pickSmallestSingles(rankMap, setOf(rank), 1)
            if (wing.size == 1) {
                candidates.add(cards.take(3) + wing)
            }
        }
    }

    private fun collectTripleWithPair(rankMap: Map<Int, List<Int>>, minRank: Int, candidates: MutableList<List<Int>>) {
        for ((rank, cards) in rankMap) {
            if (rank <= minRank || cards.size < 3) {
                continue
            }
            val wing = pickSmallestPairs(rankMap, setOf(rank), 1)
            if (wing.size == 2) {
                candidates.add(cards.take(3) + wing)
            }
        }
    }

    private fun collectChains(
        rankMap: Map<Int, List<Int>>,
        minStartRank: Int,
        chainLength: Int,
        unitCount: Int,
        candidates: MutableList<List<Int>>,
    ) {
        // 1. 遍历高于上家起点的所有连续区间，逐点数检查张数是否充足
        for (start in (minStartRank + 1)..(MAX_CHAIN_RANK - chainLength + 1)) {
            var isValidChain = true
            val selected = mutableListOf<Int>()
            for (rank in start until start + chainLength) {
                val cards = rankMap[rank]
                if (cards == null || cards.size < unitCount) {
                    isValidChain = false
                    break
                }
                selected.addAll(cards.take(unitCount))
            }
            // 2. 满足完整连段时按降序整理并加入候选集
            if (isValidChain) {
                candidates.add(sortCardsDescending(selected))
            }
        }
    }

    private fun collectAirplaneWithSingle(
        rankMap: Map<Int, List<Int>>,
        minStartRank: Int,
        chainLength: Int,
        candidates: MutableList<List<Int>>,
    ) {
        // 1. 枚举高于上家起点的连续三张主体区间
        for (start in (minStartRank + 1)..(MAX_CHAIN_RANK - chainLength + 1)) {
            val coreRanks = (start until start + chainLength).toSet()
            var isValidChain = true
            val coreCards = mutableListOf<Int>()
            for (rank in start until start + chainLength) {
                val cards = rankMap[rank]
                if (cards == null || cards.size < 3) {
                    isValidChain = false
                    break
                }
                coreCards.addAll(cards.take(3))
            }
            if (!isValidChain) {
                continue
            }
            // 2. 从非主体点数中挑选最小单牌翅膀并拼装完整候选
            val wings = pickSmallestSingles(rankMap, coreRanks, chainLength)
            if (wings.size == chainLength) {
                candidates.add(sortCardsDescending(coreCards) + wings)
            }
        }
    }

    private fun collectAirplaneWithPair(
        rankMap: Map<Int, List<Int>>,
        minStartRank: Int,
        chainLength: Int,
        candidates: MutableList<List<Int>>,
    ) {
        // 1. 枚举高于上家起点的连续三张主体区间
        for (start in (minStartRank + 1)..(MAX_CHAIN_RANK - chainLength + 1)) {
            val coreRanks = (start until start + chainLength).toSet()
            var isValidChain = true
            val coreCards = mutableListOf<Int>()
            for (rank in start until start + chainLength) {
                val cards = rankMap[rank]
                if (cards == null || cards.size < 3) {
                    isValidChain = false
                    break
                }
                coreCards.addAll(cards.take(3))
            }
            if (!isValidChain) {
                continue
            }
            // 2. 从非主体点数中挑选最小对子翅膀并拼装完整候选
            val wings = pickSmallestPairs(rankMap, coreRanks, chainLength)
            if (wings.size == chainLength * 2) {
                candidates.add(sortCardsDescending(coreCards) + wings)
            }
        }
    }

    private fun collectFourWithTwoSingle(rankMap: Map<Int, List<Int>>, minRank: Int, candidates: MutableList<List<Int>>) {
        for ((rank, cards) in rankMap) {
            if (rank <= minRank || cards.size < 4) {
                continue
            }
            val wings = pickSmallestSingles(rankMap, setOf(rank), 2)
            if (wings.size == 2) {
                candidates.add(cards.take(4) + wings)
            }
        }
    }

    private fun collectFourWithTwoPair(rankMap: Map<Int, List<Int>>, minRank: Int, candidates: MutableList<List<Int>>) {
        for ((rank, cards) in rankMap) {
            if (rank <= minRank || cards.size < 4) {
                continue
            }
            val wings = pickSmallestPairs(rankMap, setOf(rank), 2)
            if (wings.size == 4) {
                candidates.add(cards.take(4) + wings)
            }
        }
    }

    private fun collectBombs(rankMap: Map<Int, List<Int>>, minRank: Int, candidates: MutableList<List<Int>>) {
        for ((rank, cards) in rankMap) {
            if (rank > minRank && cards.size == 4) {
                candidates.add(cards.take(4))
            }
        }
    }

    private fun pickSmallestSingles(
        rankMap: Map<Int, List<Int>>,
        excludeRanks: Set<Int>,
        needCount: Int,
    ): List<Int> {
        // 1. 按散单 -> 对子 -> 三张 -> 炸弹的拆牌代价顺序遍历非排除点数
        val picked = mutableListOf<Int>()
        for (preferredCount in listOf(1, 2, 3, 4)) {
            for ((rank, cards) in rankMap) {
                if (rank in excludeRanks || cards.size != preferredCount) {
                    continue
                }
                // 2. 按牌面从小到大取够所需单牌张数后提前返回
                for (cardId in cards.reversed()) {
                    picked.add(cardId)
                    if (picked.size == needCount) {
                        return picked
                    }
                }
            }
        }
        return picked
    }

    private fun pickSmallestPairs(
        rankMap: Map<Int, List<Int>>,
        excludeRanks: Set<Int>,
        needPairs: Int,
    ): List<Int> {
        // 1. 按自然对子 -> 三张 -> 炸弹的拆牌代价顺序遍历非排除点数
        val picked = mutableListOf<Int>()
        for (preferredCount in listOf(2, 3, 4)) {
            for ((rank, cards) in rankMap) {
                if (rank in excludeRanks || cards.size != preferredCount) {
                    continue
                }
                // 2. 成对抽取牌张，凑齐所需对数后立即返回
                val pairCount = cards.size / 2
                for (pairIndex in 0 until pairCount) {
                    picked.add(cards[pairIndex * 2])
                    picked.add(cards[pairIndex * 2 + 1])
                    if (picked.size == needPairs * 2) {
                        return picked
                    }
                }
            }
        }
        return picked
    }
}
