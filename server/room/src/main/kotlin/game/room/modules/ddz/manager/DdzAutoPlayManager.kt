package game.room.modules.ddz.manager

import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.DdzPatternType
import game.room.modules.ddz.model.DdzPlayPattern
import game.room.modules.ddz.actor.DdzRoomActorState
import game.room.modules.ddz.model.DdzRoomPlayerState

/*
 功能：斗地主智能托管决策管理器，结合手牌拆分手数、敌我阵营配合、报单防线与炸弹时机做出高胜率叫分/出牌/不出决策。
 */
object DdzAutoPlayManager : IService {
    private val ddzCardRuleManager: DdzCardRuleManager
        get() = SingletonFactory.getInst(DdzCardRuleManager::class.java)

    /*
     功能：结合手牌牌力（大小王、炸弹、2、A）、拆牌手数结构与当前叫分顺位智能决策叫分值（0/1/2/3），末位无人叫分时至少叫 1 分避免流局。
     */
    fun decideBidScore(
        handCards: List<Int>,
        currentHighestBid: Int,
        bidTurnsCompleted: Int = 0,
    ): Int {
        // 1. 统计各点数张数，累加大小王、2、A、炸弹牌力分并扣减过多低单牌惩罚
        val rankCounts = countByRank(handCards)
        var powerScore = 0.0
        val hasSmallJoker = rankCounts.containsKey(DdzCardRuleManager.RANK_SMALL_JOKER)
        val hasBigJoker = rankCounts.containsKey(DdzCardRuleManager.RANK_BIG_JOKER)
        if (hasBigJoker) {
            powerScore += 4.0
        }
        if (hasSmallJoker) {
            powerScore += 3.0
        }
        if (hasSmallJoker && hasBigJoker) {
            powerScore += 3.0
        }

        val countOf2 = rankCounts[DdzCardRuleManager.RANK_2] ?: 0
        powerScore += countOf2 * 2.0

        val countOfA = rankCounts[11] ?: 0
        powerScore += countOfA * 1.0

        var lowSingles = 0
        for ((rank, count) in rankCounts) {
            if (count == 4) {
                powerScore += 5.0
            } else if (count == 1 && rank < 8) {
                lowSingles += 1
            }
        }
        if (lowSingles > 5) {
            powerScore -= (lowSingles - 5) * 0.5
        }

        // 2. 结合拆牌手数修正牌力：牌型整齐、手数少的手牌更适合抢地主
        val turnCount = decomposeHandToPlays(handCards).size
        if (turnCount <= 5) {
            powerScore += 2.5
        } else if (turnCount <= 7) {
            powerScore += 1.0
        } else if (turnCount >= 11) {
            powerScore -= 1.0
        }

        // 3. 按叫分顺位与门槛折算期望分值，末位无人叫分时兜底叫 1 分避免流局
        val onePointThreshold = if (bidTurnsCompleted == 1 && currentHighestBid == 0) {
            3.5
        } else {
            4.5
        }
        val desiredBid = when {
            powerScore >= 10.5 -> {
                3
            }
            powerScore >= 7.5 -> {
                2
            }
            powerScore >= onePointThreshold -> {
                1
            }
            else -> {
                0
            }
        }

        if (desiredBid > currentHighestBid) {
            return desiredBid
        }
        // 末位叫分且此前无人叫分：至少叫 1 分兜底开局，杜绝流局
        if (bidTurnsCompleted >= 2 && currentHighestBid == 0) {
            return 1
        }
        return 0
    }

    /*
     功能：自由首出阶段智能选牌，综合一手走完、两手必胜、队友放牌、对手报单防线与最小手数拆牌策略。
     */
    fun chooseLeadPlay(state: DdzRoomActorState, player: DdzRoomPlayerState): List<Int> {
        val handCards = ddzCardRuleManager.sortCardsDescending(player.handCards)
        if (handCards.isEmpty()) {
            return emptyList()
        }

        // 1. 整手牌本身就是合法牌型：直接一手出完获胜
        val allInOne = ddzCardRuleManager.identifyForContext(handCards, null)
        if (allInOne != null) {
            return allInOne.cards
        }

        val enemies = getEnemies(state, player)
        val enemyMinCards = enemies.minOfOrNull { it.handCards.size } ?: 17
        val nextPlayer = state.getPlayerBySeat((player.seat + 1) % 3)
        val nextIsTeammate = nextPlayer != null && !isEnemy(player, nextPlayer)

        // 2. 两手必胜检测：若手中存在不可压大牌（王炸或最大单牌/炸弹）且打完后剩一手即可直接走完，先出大牌控权
        val twoTurnWinLead = findTwoTurnGuaranteedWinLead(handCards)
        if (twoTurnWinLead != null) {
            return twoTurnWinLead
        }

        // 3. 农民配合：若下家是农民队友且报单/报双，主动送小单或小对放队友直接赢
        if (nextIsTeammate) {
            if (nextPlayer.handCards.size == 1) {
                val smallestSingle = handCards.minOrNull()
                if (smallestSingle != null) {
                    return listOf(smallestSingle)
                }
            } else if (nextPlayer.handCards.size == 2) {
                val smallPair = findSmallestPair(handCards, maxRank = 8)
                if (smallPair != null) {
                    return smallPair
                }
            }
        }

        // 4. 构建结构化拆牌候选组
        val decomposedPlays = decomposeHandToPlays(handCards)
        val nonBombPlays = decomposedPlays.filter {
            it.patternType != DdzPatternType.DdzPatternBomb &&
                it.patternType != DdzPatternType.DdzPatternRocket
        }
        if (nonBombPlays.isEmpty()) {
            return decomposedPlays.first().cards
        }

        // 5. 对手报单防线：严禁随意出小单让对手走完；优先出多张组合牌，全单牌时顶出最大单牌
        if (enemyMinCards == 1) {
            val multiCardPlays = nonBombPlays.filter { it.cards.size >= 2 }
            if (multiCardPlays.isNotEmpty()) {
                return pickBestLeadCandidate(multiCardPlays, handCards, avoidSingles = true, avoidPairs = false)
            }
            return listOf(handCards.first())
        }

        // 6. 常规高胜率首出：优先出掉能减少手数的低点数多张牌型（顺子/连对/飞机/三带/对子），保留 2、王与炸弹
        return pickBestLeadCandidate(
            candidates = nonBombPlays,
            handCards = handCards,
            avoidSingles = false,
            avoidPairs = enemyMinCards == 2,
        )
    }

    /*
     功能：跟牌阶段智能选牌（返回待出牌列表，返回 null 表示选择不出），兼顾阵营配合、手牌结构保护与炸弹时机。
     */
    fun chooseFollowPlay(
        state: DdzRoomActorState,
        player: DdzRoomPlayerState,
        lastPattern: DdzPlayPattern,
        lastPlaySeat: Int,
    ): List<Int>? {
        val handCards = ddzCardRuleManager.sortCardsDescending(player.handCards)
        val allCandidates = ddzCardRuleManager.findBeatCandidates(handCards, lastPattern)
        if (allCandidates.isEmpty()) {
            return null
        }

        // 1. 只要能直接清空手牌获胜，无条件出牌
        val winningPlay = allCandidates.firstOrNull { it.size == handCards.size }
        if (winningPlay != null) {
            return winningPlay
        }

        val lastPlayer = state.getPlayerBySeat(lastPlaySeat)
        val fromTeammate = lastPlayer != null && !isEnemy(player, lastPlayer)
        val enemies = getEnemies(state, player)
        val enemyMinCards = enemies.minOfOrNull { it.handCards.size } ?: 17
        val enemyInDanger = enemyMinCards <= 4 || (lastPlayer != null && !fromTeammate && lastPlayer.handCards.size <= 5)

        val nonBombCandidates = mutableListOf<Pair<List<Int>, DdzPlayPattern>>()
        val bombCandidates = mutableListOf<Pair<List<Int>, DdzPlayPattern>>()
        for (cards in allCandidates) {
            val pattern = ddzCardRuleManager.identifyForContext(cards, lastPattern) ?: continue
            if (pattern.patternType == DdzPatternType.DdzPatternBomb ||
                pattern.patternType == DdzPatternType.DdzPatternRocket
            ) {
                bombCandidates.add(cards to pattern)
            } else {
                nonBombCandidates.add(cards to pattern)
            }
        }

        // 2. 农民队友保护：绝不盲目压队友大牌或快赢的队友
        if (fromTeammate) {
            if (lastPlayer.handCards.size <= 3) {
                return null
            }
            if (isStrongControlPattern(lastPattern)) {
                return null
            }
            // 仅当队友出的是小单/小对且己方能顺手出中低牌不损结构时才接牌
            val gentleTakeover = nonBombCandidates
                .filter { (_, pat) -> pat.mainRank <= 10 }
                .maxByOrNull { (cards, pat) -> scoreFollowCandidate(handCards, cards, pat, enemyInDanger = false) }
            if (gentleTakeover != null) {
                val baseScore = evaluateRemainingHand(handCards)
                val afterScore = evaluateRemainingHand(removeCards(handCards, gentleTakeover.first))
                if (afterScore >= baseScore - 15) {
                    return gentleTakeover.first
                }
            }
            return null
        }

        // 3. 面对对手：优先从非炸弹候选中挑选对整体胜率最优的一手
        val baseHandScore = evaluateRemainingHand(handCards)
        if (nonBombCandidates.isNotEmpty()) {
            var bestCards: List<Int>? = null
            var bestScore = Int.MIN_VALUE
            for ((cards, pat) in nonBombCandidates) {
                val score = scoreFollowCandidate(handCards, cards, pat, enemyInDanger)
                if (score > bestScore) {
                    bestScore = score
                    bestCards = cards
                }
            }
            if (bestCards != null) {
                // 对手处于危险余牌或己方出牌不严重自残时，果断压制
                val afterHandScore = evaluateRemainingHand(removeCards(handCards, bestCards))
                if (enemyInDanger || afterHandScore >= baseHandScore - 85) {
                    return bestCards
                }
            }
        }

        // 4. 炸弹/王炸时机判定：仅在必胜收尾、对手即将走完或压制大牌型威胁时出手
        if (bombCandidates.isNotEmpty()) {
            val bestBomb = chooseStrategicBomb(
                handCards = handCards,
                bombCandidates = bombCandidates,
                lastPattern = lastPattern,
                enemyMinCards = enemyMinCards,
                lastPlayerCards = lastPlayer?.handCards?.size ?: 17,
            )
            if (bestBomb != null) {
                return bestBomb
            }
        }

        return null
    }

    /*
     功能：将手牌按最小手数启发式拆分为一组自然牌型（保留王炸、炸弹，优先成顺子/连对/飞机/三带）。
     */
    fun decomposeHandToPlays(handCards: List<Int>): List<DdzPlayPattern> {
        val remaining = handCards.toMutableList()
        val plays = mutableListOf<DdzPlayPattern>()

        // 1. 提取王炸
        if (DdzCardRuleManager.SMALL_JOKER in remaining && DdzCardRuleManager.BIG_JOKER in remaining) {
            val rocketCards = listOf(DdzCardRuleManager.BIG_JOKER, DdzCardRuleManager.SMALL_JOKER)
            remaining.removeAll(rocketCards.toSet())
            plays.add(DdzPlayPattern(DdzPatternType.DdzPatternRocket, DdzCardRuleManager.RANK_BIG_JOKER, 1, rocketCards))
        }

        // 2. 提取炸弹（不随意拆炸弹）
        val rankMap = groupByRank(remaining)
        for ((rank, cards) in rankMap) {
            if (cards.size == 4) {
                remaining.removeAll(cards.toSet())
                plays.add(DdzPlayPattern(DdzPatternType.DdzPatternBomb, rank, 1, cards.sortedDescending()))
            }
        }

        // 3. 提取飞机（>=2 组连续三张）
        extractChainsInto(remaining, unitCount = 3, minLen = 2, patternType = DdzPatternType.DdzPatternAirplane, out = plays)
        // 4. 提取连对（>=3 组连续对子）
        extractChainsInto(remaining, unitCount = 2, minLen = 3, patternType = DdzPatternType.DdzPatternDoubleStraight, out = plays)
        // 5. 提取顺子（>=5 张连续单牌）
        extractChainsInto(remaining, unitCount = 1, minLen = 5, patternType = DdzPatternType.DdzPatternStraight, out = plays)

        // 6. 收集剩余三张、对子、单张
        val leftMap = groupByRank(remaining)
        val triples = mutableListOf<Pair<Int, List<Int>>>()
        val pairs = mutableListOf<Pair<Int, List<Int>>>()
        val singles = mutableListOf<Pair<Int, List<Int>>>()

        for (rank in leftMap.keys.sorted()) {
            val cards = leftMap.getValue(rank).sortedDescending()
            when (cards.size) {
                3 -> {
                    triples.add(rank to cards)
                }
                2 -> {
                    pairs.add(rank to cards)
                }
                1 -> {
                    singles.add(rank to cards)
                }
            }
        }

        // 7. 为飞机与三张匹配小单牌或小对子作为翅膀，显著减少手数
        val enrichedPlays = mutableListOf<DdzPlayPattern>()
        for (play in plays) {
            if (play.patternType == DdzPatternType.DdzPatternAirplane) {
                val wingSingles = takeLowWings(singles, play.chainLength, maxRank = 10)
                if (wingSingles != null) {
                    enrichedPlays.add(
                        DdzPlayPattern(
                            DdzPatternType.DdzPatternAirplaneWithSingle,
                            play.mainRank,
                            play.chainLength,
                            play.cards + wingSingles,
                        ),
                    )
                } else {
                    val wingPairs = takeLowWings(pairs, play.chainLength, maxRank = 9)
                    if (wingPairs != null) {
                        enrichedPlays.add(
                            DdzPlayPattern(
                                DdzPatternType.DdzPatternAirplaneWithPair,
                                play.mainRank,
                                play.chainLength,
                                play.cards + wingPairs,
                            ),
                        )
                    } else {
                        enrichedPlays.add(play)
                    }
                }
            } else {
                enrichedPlays.add(play)
            }
        }

        for ((tripleRank, tripleCards) in triples) {
            val lowSingle = takeLowWings(singles, 1, maxRank = 10)
            if (lowSingle != null) {
                enrichedPlays.add(
                    DdzPlayPattern(DdzPatternType.DdzPatternTripleWithOne, tripleRank, 1, tripleCards + lowSingle),
                )
            } else {
                val lowPair = takeLowWings(pairs, 1, maxRank = 9)
                if (lowPair != null) {
                    enrichedPlays.add(
                        DdzPlayPattern(DdzPatternType.DdzPatternTripleWithPair, tripleRank, 1, tripleCards + lowPair),
                    )
                } else {
                    enrichedPlays.add(DdzPlayPattern(DdzPatternType.DdzPatternTriple, tripleRank, 1, tripleCards))
                }
            }
        }

        for ((pairRank, pairCards) in pairs) {
            enrichedPlays.add(DdzPlayPattern(DdzPatternType.DdzPatternPair, pairRank, 1, pairCards))
        }
        for ((singleRank, singleCards) in singles) {
            enrichedPlays.add(DdzPlayPattern(DdzPatternType.DdzPatternSingle, singleRank, 1, singleCards))
        }

        return enrichedPlays
    }

    /*
     功能：评估剩余手牌的胜率估值（越高越好：手数越少、大牌控场越多、弱散牌越少估值越高）。
     */
    fun evaluateRemainingHand(remainingCards: List<Int>): Int {
        // 1. 剩牌为空直接返回最高胜率估值，否则拆分为自然手数并赋基础手数惩罚分
        if (remainingCards.isEmpty()) {
            return 100_000
        }
        val plays = decomposeHandToPlays(remainingCards)
        var score = -plays.size * 100
        // 2. 逐手叠加王炸、炸弹、大单、大对的控场加分与小散单扣分
        for (play in plays) {
            when (play.patternType) {
                DdzPatternType.DdzPatternRocket -> {
                    score += 85
                }
                DdzPatternType.DdzPatternBomb -> {
                    score += 65 + play.mainRank * 2
                }
                DdzPatternType.DdzPatternSingle -> {
                    score += when {
                        play.mainRank == DdzCardRuleManager.RANK_BIG_JOKER -> 28
                        play.mainRank == DdzCardRuleManager.RANK_SMALL_JOKER -> 22
                        play.mainRank == DdzCardRuleManager.RANK_2 -> 15
                        play.mainRank == 11 -> 6
                        play.mainRank < 7 -> -8
                        else -> 0
                    }
                }
                DdzPatternType.DdzPatternPair -> {
                    if (play.mainRank == DdzCardRuleManager.RANK_2) {
                        score += 22
                    } else if (play.mainRank == 11) {
                        score += 10
                    }
                }
                else -> {
                    // 组合牌本身已经通过减少 plays.size 体现高价值
                }
            }
        }
        return score
    }

    private fun findTwoTurnGuaranteedWinLead(handCards: List<Int>): List<Int>? {
        // 1. 拆分当前手牌，仅当恰好剩余 2 手时继续判定
        val plays = decomposeHandToPlays(handCards)
        if (plays.size != 2) {
            return null
        }
        // 2. 若其中一手为不可压控场大牌，优先返回该手以锁定两手必胜
        val firstPlay = plays[0]
        val secondPlay = plays[1]
        if (isUnbeatableControl(firstPlay)) {
            return firstPlay.cards
        }
        if (isUnbeatableControl(secondPlay)) {
            return secondPlay.cards
        }
        return null
    }

    private fun isUnbeatableControl(pattern: DdzPlayPattern): Boolean {
        return pattern.patternType == DdzPatternType.DdzPatternRocket ||
            pattern.patternType == DdzPatternType.DdzPatternBomb ||
            (pattern.patternType == DdzPatternType.DdzPatternSingle && pattern.mainRank == DdzCardRuleManager.RANK_BIG_JOKER)
    }

    private fun pickBestLeadCandidate(
        candidates: List<DdzPlayPattern>,
        handCards: List<Int>,
        avoidSingles: Boolean,
        avoidPairs: Boolean,
    ): List<Int> {
        // 1. 初始化默认首出候选与最高分基准
        var bestPlay = candidates.first()
        var bestScore = Int.MIN_VALUE
        // 2. 遍历候选牌型，综合余牌估值、出牌张数、点数及对手防线约束打分择优
        for (play in candidates) {
            val remaining = removeCards(handCards, play.cards)
            var score = evaluateRemainingHand(remaining)
            // 优先甩掉张数多、点数低的组合牌（顺子/连对/飞机/三带）
            score += play.cards.size * 12
            score -= play.mainRank * 9
            if (play.patternType == DdzPatternType.DdzPatternSingle && avoidSingles) {
                score -= 120
            }
            if (play.patternType == DdzPatternType.DdzPatternPair && avoidPairs) {
                score -= 60
            }
            // 尽量不主动把大王/小王/2 当作首出小牌打掉
            if (play.mainRank >= DdzCardRuleManager.RANK_2) {
                score -= 55
            }
            if (score > bestScore) {
                bestScore = score
                bestPlay = play
            }
        }
        return bestPlay.cards
    }

    private fun scoreFollowCandidate(
        handCards: List<Int>,
        cards: List<Int>,
        pattern: DdzPlayPattern,
        enemyInDanger: Boolean,
    ): Int {
        // 1. 计算打出该候选牌后的剩余手牌基础估值，并倾向优先消耗较小点数
        val remaining = removeCards(handCards, cards)
        var score = evaluateRemainingHand(remaining)
        // 尽量用能压过的最小牌去压，把大牌留到后面
        score -= pattern.mainRank * 6
        // 2. 若对手余牌告急，额外提高压大牌抢权的权重
        if (enemyInDanger) {
            // 对手快走完时，压大一点拿牌权价值更高
            score += pattern.mainRank * 2 + 40
        }
        return score
    }

    private fun chooseStrategicBomb(
        handCards: List<Int>,
        bombCandidates: List<Pair<List<Int>, DdzPlayPattern>>,
        lastPattern: DdzPlayPattern,
        enemyMinCards: Int,
        lastPlayerCards: Int,
    ): List<Int>? {
        // 1. 将可用炸弹按普通炸弹优先于王炸、点数从小到大排序并预估炸后手数
        val orderedBombs = bombCandidates.sortedWith(
            compareBy<Pair<List<Int>, DdzPlayPattern>> {
                if (it.second.patternType == DdzPatternType.DdzPatternRocket) 1 else 0
            }.thenBy { it.second.mainRank },
        )
        val smallestBomb = orderedBombs.first().first
        val remainingAfterBomb = removeCards(handCards, smallestBomb)
        val remainingTurns = decomposeHandToPlays(remainingAfterBomb).size

        // 2. 按必胜收尾、对手告急、压制大组合与多炸抢权四类时机决定是否出炸
        // 条件 1：炸完之后最多 2 手就能走完（极高胜率收尾）
        if (remainingTurns <= 2) {
            return smallestBomb
        }
        // 条件 2：对手即将走完（报单/报双/余牌 <= 4），必须果断拦截
        if (enemyMinCards <= 3 || lastPlayerCards <= 4) {
            return smallestBomb
        }
        // 条件 3：对手甩出大组合（>= 5 张）且对手手牌已不多（<= 7 张）
        if (lastPattern.cards.size >= 5 && lastPlayerCards <= 7) {
            return smallestBomb
        }
        // 条件 4：自己手里有 2 副及以上炸弹/王炸，且对手余牌 <= 6 张，果断抢权
        if (orderedBombs.size >= 2 && enemyMinCards <= 6) {
            return smallestBomb
        }
        return null
    }

    private fun isStrongControlPattern(pattern: DdzPlayPattern): Boolean {
        // 1. 炸弹、火箭与成套长组合牌一律视为强控场牌型
        return when (pattern.patternType) {
            DdzPatternType.DdzPatternBomb,
            DdzPatternType.DdzPatternRocket,
            DdzPatternType.DdzPatternStraight,
            DdzPatternType.DdzPatternDoubleStraight,
            DdzPatternType.DdzPatternAirplane,
            DdzPatternType.DdzPatternAirplaneWithSingle,
            DdzPatternType.DdzPatternAirplaneWithPair,
            DdzPatternType.DdzPatternFourWithTwoSingle,
            DdzPatternType.DdzPatternFourWithTwoPair,
            -> {
                true
            }
            // 2. 单张、对子与三张按核心点数门槛判断是否属于强控牌
            DdzPatternType.DdzPatternSingle -> {
                pattern.mainRank >= 11 // A / 2 / 王
            }
            DdzPatternType.DdzPatternPair -> {
                pattern.mainRank >= 9 // QQ 及以上
            }
            DdzPatternType.DdzPatternTriple,
            DdzPatternType.DdzPatternTripleWithOne,
            DdzPatternType.DdzPatternTripleWithPair,
            -> {
                pattern.mainRank >= 8 // JJJ 及以上
            }
            else -> {
                false
            }
        }
    }

    private fun isEnemy(self: DdzRoomPlayerState, other: DdzRoomPlayerState): Boolean {
        if (self.seat == other.seat) {
            return false
        }
        return self.isLandlord != other.isLandlord
    }

    private fun getEnemies(state: DdzRoomActorState, self: DdzRoomPlayerState): List<DdzRoomPlayerState> {
        return state.orderedPlayers().filter { isEnemy(self, it) }
    }

    private fun findSmallestPair(handCards: List<Int>, maxRank: Int): List<Int>? {
        val rankMap = groupByRank(handCards)
        for (rank in rankMap.keys.sorted()) {
            if (rank > maxRank) {
                break
            }
            val cards = rankMap.getValue(rank)
            if (cards.size == 2) {
                return cards.sortedDescending()
            }
        }
        return null
    }

    private fun extractChainsInto(
        remaining: MutableList<Int>,
        unitCount: Int,
        minLen: Int,
        patternType: DdzPatternType,
        out: MutableList<DdzPlayPattern>,
    ) {
        // 1. 循环扫描剩余手牌，查找满足最小长度的最长连续顺子/连对/飞机区间
        while (true) {
            val rankMap = groupByRank(remaining)
            var bestStart = -1
            var bestLen = 0
            var curStart = -1
            var curLen = 0
            for (rank in 0..DdzCardRuleManager.MAX_CHAIN_RANK) {
                val count = rankMap[rank]?.size ?: 0
                val eligible = if (unitCount == 1) {
                    count in 1..2
                } else {
                    count == unitCount
                }
                if (eligible) {
                    if (curStart == -1) {
                        curStart = rank
                        curLen = 1
                    } else {
                        curLen += 1
                    }
                    if (curLen >= minLen && curLen > bestLen) {
                        bestStart = curStart
                        bestLen = curLen
                    }
                } else {
                    curStart = -1
                    curLen = 0
                }
            }
            if (bestStart == -1) {
                return
            }
            // 2. 抽出命中区间的牌组并从剩余牌池移除，写入输出牌型列表
            val picked = mutableListOf<Int>()
            for (rank in bestStart until bestStart + bestLen) {
                val cards = rankMap.getValue(rank).sortedDescending().take(unitCount)
                picked.addAll(cards)
            }
            remaining.removeAll(picked.toSet())
            out.add(DdzPlayPattern(patternType, bestStart, bestLen, ddzCardRuleManager.sortCardsDescending(picked)))
        }
    }

    private fun takeLowWings(
        pool: MutableList<Pair<Int, List<Int>>>,
        count: Int,
        maxRank: Int,
    ): List<Int>? {
        val eligible = pool.filter { it.first <= maxRank }
        if (eligible.size < count) {
            return null
        }
        val chosen = eligible.take(count)
        pool.removeAll(chosen.toSet())
        return chosen.flatMap { it.second }
    }

    private fun countByRank(cards: List<Int>): Map<Int, Int> {
        val map = LinkedHashMap<Int, Int>()
        for (cardId in cards) {
            val rank = ddzCardRuleManager.cardRank(cardId)
            map[rank] = (map[rank] ?: 0) + 1
        }
        return map
    }

    private fun groupByRank(cards: List<Int>): Map<Int, List<Int>> {
        val map = LinkedHashMap<Int, MutableList<Int>>()
        for (cardId in cards) {
            val rank = ddzCardRuleManager.cardRank(cardId)
            map.computeIfAbsent(rank) { mutableListOf() }.add(cardId)
        }
        return map
    }

    private fun removeCards(handCards: List<Int>, played: List<Int>): List<Int> {
        val playedSet = played.toHashSet()
        return handCards.filter { it !in playedSet }
    }
}
