package game.room.modules.ddz.manager

import game.common.actor.Actor
import game.common.db.model.DdzRecordedAction
import game.common.modules.ddz.config.DdzConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.DdzBidPush
import game.proto.DdzBidReq
import game.proto.DdzBidResp
import game.proto.DdzLandlordDecidedPush
import game.proto.DdzLastActionKind
import game.proto.DdzPassResp
import game.proto.DdzPatternType
import game.proto.DdzPhase
import game.proto.DdzPlayPush
import game.proto.DdzPlayReq
import game.proto.DdzPlayResp
import game.proto.DdzReplayActionKind
import game.proto.DdzSpringType
import game.proto.DdzTrusteeReq
import game.proto.DdzTrusteeResp
import game.proto.ErrorCode
import game.room.modules.ddz.model.DdzRoomActorId
import game.room.modules.ddz.model.DdzRoomActorState
import game.room.modules.ddz.model.DdzRoomPlayerState

/*
 功能：斗地主叫分、流局重发、出牌/不出合法性校验、倍率/春天计算与胜负判定管理器。
 */
object DdzRoomPlayManager : IService {
    private val ddzCardRuleManager: DdzCardRuleManager
        get() = SingletonFactory.getInst(DdzCardRuleManager::class.java)

    private val ddzRoomTimerManager: DdzRoomTimerManager
        get() = SingletonFactory.getInst(DdzRoomTimerManager::class.java)

    private val ddzRoomLifecycleManager: DdzRoomLifecycleManager
        get() = SingletonFactory.getInst(DdzRoomLifecycleManager::class.java)

    /*
     功能：处理玩家主动叫分请求。
     */
    suspend fun handleBid(
        actor: Actor<DdzRoomActorId, DdzRoomActorState>,
        playerId: Long,
        request: DdzBidReq,
    ): DdzBidResp {
        val state = actor.state
        if (state.finished || state.turnState.phase != DdzPhase.DdzPhaseBidding) {
            return DdzBidResp.newBuilder().setCode(ErrorCode.DdzInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return DdzBidResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        if (player.seat != state.turnState.currentTurnSeat) {
            return DdzBidResp.newBuilder().setCode(ErrorCode.DdzNotYourTurn).build()
        }
        val score = request.score
        if (!isValidBidScore(score, state.turnState.highestBid)) {
            return DdzBidResp.newBuilder().setCode(ErrorCode.DdzInvalidBid).build()
        }

        if (player.trustee) {
            ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = false)
        }
        executeBid(actor, player, score, autoTrustee = false)
        return DdzBidResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：执行已校验的叫分动作（玩家手动与托管代打共用）。
     */
    suspend fun executeBid(
        actor: Actor<DdzRoomActorId, DdzRoomActorState>,
        player: DdzRoomPlayerState,
        bidScore: Int,
        autoTrustee: Boolean,
    ) {
        val state = actor.state
        val turnState = state.turnState
        player.bidScore = bidScore
        player.lastActionKind = DdzLastActionKind.DdzActionBid
        player.lastActionBidScore = bidScore
        player.lastActionPlay = null

        if (bidScore > turnState.highestBid) {
            turnState.highestBid = bidScore
            turnState.highestBidSeat = player.seat
        }
        turnState.bidTurnsCompleted += 1

        state.replayActions.add(
            DdzRecordedAction(
                kind = DdzReplayActionKind.DdzReplayBid.number,
                seat = player.seat,
                bidScore = bidScore,
                multiplierAfter = turnState.highestBid.coerceAtLeast(1),
                autoTrustee = autoTrustee,
            ),
        )

        // 1. 叫 3 分立即定地主
        if (bidScore == 3) {
            broadcastBidPush(state, player.seat, bidScore, nextTurnSeat = -1, turnRemainMs = 0L, autoTrustee = autoTrustee)
            decideLandlord(state, player.seat, bidScore = 3)
            return
        }

        // 2. 三人均已叫完
        if (turnState.bidTurnsCompleted >= 3) {
            if (turnState.highestBidSeat >= 0) {
                broadcastBidPush(state, player.seat, bidScore, nextTurnSeat = -1, turnRemainMs = 0L, autoTrustee = autoTrustee)
                decideLandlord(state, turnState.highestBidSeat, bidScore = turnState.highestBid)
                return
            }

            // 三人均不叫 -> 流局重发或达到上限指定首叫 1 分地主
            if (turnState.redealCount < DdzConfigModule.maxRedealCount) {
                broadcastBidPush(state, player.seat, bidScore, nextTurnSeat = -1, turnRemainMs = 0L, autoTrustee = autoTrustee)
                turnState.redealCount += 1
                val nextFirstBidSeat = (turnState.firstBidSeat + 1) % 3
                ddzRoomLifecycleManager.dealNewRound(state, firstBidSeat = nextFirstBidSeat)
                return
            }

            broadcastBidPush(state, player.seat, bidScore, nextTurnSeat = -1, turnRemainMs = 0L, autoTrustee = autoTrustee)
            decideLandlord(state, turnState.firstBidSeat, bidScore = 1)
            return
        }

        // 3. 轮转下一位叫分
        val nextSeat = (player.seat + 1) % 3
        turnState.currentTurnSeat = nextSeat
        val remainMs = ddzRoomTimerManager.scheduleCurrentTurn(state)
        broadcastBidPush(state, player.seat, bidScore, nextTurnSeat = nextSeat, turnRemainMs = remainMs, autoTrustee = autoTrustee)
    }

    /*
     功能：处理玩家主动出牌请求。
     */
    suspend fun handlePlay(
        actor: Actor<DdzRoomActorId, DdzRoomActorState>,
        playerId: Long,
        request: DdzPlayReq,
    ): DdzPlayResp {
        val state = actor.state
        if (state.finished || state.turnState.phase != DdzPhase.DdzPhasePlaying) {
            return DdzPlayResp.newBuilder().setCode(ErrorCode.DdzInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return DdzPlayResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        if (player.seat != state.turnState.currentTurnSeat) {
            return DdzPlayResp.newBuilder().setCode(ErrorCode.DdzNotYourTurn).build()
        }

        val cards = request.cardsList
        if (!ddzCardRuleManager.containsAllCards(player.handCards, cards)) {
            return DdzPlayResp.newBuilder().setCode(ErrorCode.DdzInvalidCards).build()
        }

        val turnState = state.turnState
        val activeLastPattern = if (turnState.lastPlaySeat == -1 || turnState.lastPlaySeat == player.seat) {
            null
        } else {
            turnState.lastPattern
        }

        val identifiedPattern = ddzCardRuleManager.identifyForContext(cards, activeLastPattern)
            ?: return DdzPlayResp.newBuilder().setCode(ErrorCode.DdzInvalidCards).build()
        if (activeLastPattern != null && !ddzCardRuleManager.canBeat(identifiedPattern, activeLastPattern)) {
            return DdzPlayResp.newBuilder().setCode(ErrorCode.DdzCannotBeatLast).build()
        }

        if (player.trustee) {
            ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = false)
        }
        executePlay(actor, player, identifiedPattern.cards, autoTrustee = false, preIdentifiedPattern = identifiedPattern)
        return DdzPlayResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：执行已校验的出牌动作（玩家手动与托管代打共用）。
     */
    suspend fun executePlay(
        actor: Actor<DdzRoomActorId, DdzRoomActorState>,
        player: DdzRoomPlayerState,
        cards: List<Int>,
        autoTrustee: Boolean,
        preIdentifiedPattern: game.room.modules.ddz.model.DdzPlayPattern? = null,
    ) {
        val state = actor.state
        val turnState = state.turnState
        val activeLastPattern = if (turnState.lastPlaySeat == -1 || turnState.lastPlaySeat == player.seat) {
            null
        } else {
            turnState.lastPattern
        }
        val pattern = preIdentifiedPattern
            ?: ddzCardRuleManager.identifyForContext(cards, activeLastPattern)
            ?: return

        val playedSet = pattern.cards.toHashSet()
        player.handCards.removeAll(playedSet)
        player.playCount += 1
        player.lastActionKind = DdzLastActionKind.DdzActionPlay
        player.lastActionPlay = pattern

        if (pattern.patternType == DdzPatternType.DdzPatternBomb ||
            pattern.patternType == DdzPatternType.DdzPatternRocket
        ) {
            turnState.bombCount += 1
            turnState.multiplier = (turnState.multiplier * 2).coerceAtMost(state.maxMultiplier)
        }

        turnState.lastPlaySeat = player.seat
        turnState.lastPattern = pattern
        turnState.passCount = 0

        state.replayActions.add(
            DdzRecordedAction(
                kind = DdzReplayActionKind.DdzReplayPlay.number,
                seat = player.seat,
                cards = pattern.cards,
                patternType = pattern.patternType.number,
                multiplierAfter = turnState.multiplier,
                autoTrustee = autoTrustee,
            ),
        )

        if (player.handCards.isEmpty()) {
            val springType = evaluateSpringType(state, winnerSeat = player.seat)
            if (springType != DdzSpringType.DdzSpringNone) {
                turnState.multiplier = (turnState.multiplier * 2).coerceAtMost(state.maxMultiplier)
            }
            state.cancelTurnTimer()
            turnState.currentTurnSeat = -1
            turnState.phase = DdzPhase.DdzPhaseFinished

            val playPush = DdzPlayPush.newBuilder()
                .setRoomId(state.roomId)
                .setSeat(player.seat)
                .setIsPass(false)
                .setPlay(pattern.toProto())
                .setRemainCardCount(0)
                .setMultiplier(turnState.multiplier)
                .setBombCount(turnState.bombCount)
                .setNextTurnSeat(-1)
                .setTurnRemainMs(0L)
                .setNewRound(false)
                .setAutoTrustee(autoTrustee)
                .build()
            ddzRoomLifecycleManager.broadcastToOnlinePlayers(state, playPush)

            ddzRoomLifecycleManager.finishGame(actor, winnerSeat = player.seat, springType = springType)
            return
        }

        val nextSeat = (player.seat + 1) % 3
        turnState.currentTurnSeat = nextSeat
        val nextPlayer = state.getPlayerBySeat(nextSeat)
        if (nextPlayer != null) {
            nextPlayer.lastActionKind = DdzLastActionKind.DdzActionNone
            nextPlayer.lastActionPlay = null
        }
        val remainMs = ddzRoomTimerManager.scheduleCurrentTurn(state)

        val playPush = DdzPlayPush.newBuilder()
            .setRoomId(state.roomId)
            .setSeat(player.seat)
            .setIsPass(false)
            .setPlay(pattern.toProto())
            .setRemainCardCount(player.handCards.size)
            .setMultiplier(turnState.multiplier)
            .setBombCount(turnState.bombCount)
            .setNextTurnSeat(nextSeat)
            .setTurnRemainMs(remainMs)
            .setNewRound(false)
            .setAutoTrustee(autoTrustee)
            .build()
        ddzRoomLifecycleManager.broadcastToOnlinePlayers(state, playPush)
    }

    /*
     功能：处理玩家主动不出/过牌请求。
     */
    fun handlePass(
        actor: Actor<DdzRoomActorId, DdzRoomActorState>,
        playerId: Long,
    ): DdzPassResp {
        val state = actor.state
        if (state.finished || state.turnState.phase != DdzPhase.DdzPhasePlaying) {
            return DdzPassResp.newBuilder().setCode(ErrorCode.DdzInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return DdzPassResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        if (player.seat != state.turnState.currentTurnSeat) {
            return DdzPassResp.newBuilder().setCode(ErrorCode.DdzNotYourTurn).build()
        }
        if (state.turnState.lastPlaySeat == -1 || state.turnState.lastPlaySeat == player.seat) {
            return DdzPassResp.newBuilder().setCode(ErrorCode.DdzCannotPass).build()
        }

        if (player.trustee) {
            ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = false)
        }
        executePass(actor, player, autoTrustee = false)
        return DdzPassResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：执行已校验的不出/过牌动作（玩家手动与托管代打共用）。
     */
    fun executePass(
        actor: Actor<DdzRoomActorId, DdzRoomActorState>,
        player: DdzRoomPlayerState,
        autoTrustee: Boolean,
    ) {
        val state = actor.state
        val turnState = state.turnState
        player.lastActionKind = DdzLastActionKind.DdzActionPass
        player.lastActionPlay = null
        turnState.passCount += 1

        val nextSeat = (player.seat + 1) % 3
        val newRound = turnState.passCount >= 2 || nextSeat == turnState.lastPlaySeat
        if (newRound) {
            turnState.lastPlaySeat = -1
            turnState.lastPattern = null
            turnState.passCount = 0
            for (seatPlayer in state.orderedPlayers()) {
                if (seatPlayer.seat == nextSeat) {
                    seatPlayer.lastActionKind = DdzLastActionKind.DdzActionNone
                    seatPlayer.lastActionPlay = null
                }
            }
        } else {
            val nextPlayer = state.getPlayerBySeat(nextSeat)
            if (nextPlayer != null) {
                nextPlayer.lastActionKind = DdzLastActionKind.DdzActionNone
                nextPlayer.lastActionPlay = null
            }
        }

        state.replayActions.add(
            DdzRecordedAction(
                kind = DdzReplayActionKind.DdzReplayPass.number,
                seat = player.seat,
                multiplierAfter = turnState.multiplier,
                autoTrustee = autoTrustee,
            ),
        )

        turnState.currentTurnSeat = nextSeat
        val remainMs = ddzRoomTimerManager.scheduleCurrentTurn(state)

        val playPush = DdzPlayPush.newBuilder()
            .setRoomId(state.roomId)
            .setSeat(player.seat)
            .setIsPass(true)
            .setRemainCardCount(player.handCards.size)
            .setMultiplier(turnState.multiplier)
            .setBombCount(turnState.bombCount)
            .setNextTurnSeat(nextSeat)
            .setTurnRemainMs(remainMs)
            .setNewRound(newRound)
            .setAutoTrustee(autoTrustee)
            .build()
        ddzRoomLifecycleManager.broadcastToOnlinePlayers(state, playPush)
    }

    /*
     功能：处理玩家手动切换托管状态请求。
     */
    fun handleTrustee(
        state: DdzRoomActorState,
        playerId: Long,
        request: DdzTrusteeReq,
    ): DdzTrusteeResp {
        if (state.finished) {
            return DdzTrusteeResp.newBuilder().setCode(ErrorCode.DdzInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return DdzTrusteeResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()

        ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = request.enabled)
        return DdzTrusteeResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setEnabled(player.trustee)
            .build()
    }

    /*
     功能：判定春天（地主胜且两农民 0 出牌）与反春（农民胜且地主仅出开局 1 手）。
     */
    fun evaluateSpringType(state: DdzRoomActorState, winnerSeat: Int): DdzSpringType {
        val landlordSeat = state.turnState.landlordSeat
        val landlord = state.getPlayerBySeat(landlordSeat) ?: return DdzSpringType.DdzSpringNone
        if (winnerSeat == landlordSeat) {
            val anyFarmerPlayed = state.orderedPlayers().any { it.seat != landlordSeat && it.playCount > 0 }
            return if (!anyFarmerPlayed) {
                DdzSpringType.DdzSpringLandlord
            } else {
                DdzSpringType.DdzSpringNone
            }
        }
        return if (landlord.playCount <= 1) {
            DdzSpringType.DdzSpringFarmer
        } else {
            DdzSpringType.DdzSpringNone
        }
    }

    /*
     功能：校验叫分数值是否合法（0 或严格高于当前最高分且在 1..3 之间）。
     */
    fun isValidBidScore(score: Int, currentHighestBid: Int): Boolean {
        if (score == 0) {
            return true
        }
        return score in 1..3 && score > currentHighestBid
    }

    private fun decideLandlord(state: DdzRoomActorState, landlordSeat: Int, bidScore: Int) {
        val turnState = state.turnState
        val landlord = state.getPlayerBySeat(landlordSeat) ?: return
        landlord.isLandlord = true
        landlord.handCards.addAll(state.bottomCards)
        val sortedHand = ddzCardRuleManager.sortCardsDescending(landlord.handCards)
        landlord.handCards.clear()
        landlord.handCards.addAll(sortedHand)

        turnState.landlordSeat = landlordSeat
        turnState.highestBid = bidScore
        turnState.multiplier = bidScore.coerceIn(1, state.maxMultiplier)
        turnState.phase = DdzPhase.DdzPhasePlaying
        turnState.currentTurnSeat = landlordSeat
        turnState.lastPlaySeat = -1
        turnState.lastPattern = null
        turnState.passCount = 0

        for (seatPlayer in state.orderedPlayers()) {
            seatPlayer.lastActionKind = DdzLastActionKind.DdzActionNone
            seatPlayer.lastActionBidScore = 0
            seatPlayer.lastActionPlay = null
        }

        state.replayActions.add(
            DdzRecordedAction(
                kind = DdzReplayActionKind.DdzReplayLandlordDecide.number,
                seat = landlordSeat,
                bidScore = bidScore,
                cards = state.bottomCards.toList(),
                multiplierAfter = turnState.multiplier,
            ),
        )

        val remainMs = ddzRoomTimerManager.scheduleCurrentTurn(state)
        val decidedPush = DdzLandlordDecidedPush.newBuilder()
            .setRoomId(state.roomId)
            .setLandlordSeat(landlordSeat)
            .setBidScore(bidScore)
            .setMultiplier(turnState.multiplier)
            .addAllBottomCards(state.bottomCards)
            .setLandlordCardCount(landlord.handCards.size)
            .setCurrentTurnSeat(landlordSeat)
            .setTurnRemainMs(remainMs)
            .build()
        ddzRoomLifecycleManager.broadcastToOnlinePlayers(state, decidedPush)
    }

    private fun broadcastBidPush(
        state: DdzRoomActorState,
        seat: Int,
        bidScore: Int,
        nextTurnSeat: Int,
        turnRemainMs: Long,
        autoTrustee: Boolean,
    ) {
        val push = DdzBidPush.newBuilder()
            .setRoomId(state.roomId)
            .setSeat(seat)
            .setBidScore(bidScore)
            .setHighestBid(state.turnState.highestBid)
            .setNextTurnSeat(nextTurnSeat)
            .setTurnRemainMs(turnRemainMs)
            .setAutoTrustee(autoTrustee)
            .build()
        ddzRoomLifecycleManager.broadcastToOnlinePlayers(state, push)
    }
}
