package game.room.modules.ddz.manager

import game.room.modules.ddz.actor.DdzRoomActor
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
import game.room.modules.ddz.actor.DdzRoomActorId
import game.room.modules.ddz.actor.DdzRoomActorState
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
        ddzRoomActor: DdzRoomActor,
        playerId: Long,
        ddzBidReq: DdzBidReq,
    ): DdzBidResp {
        // 1. 校验对局阶段、玩家归属、当前行动轮次与叫分数值合法性
        val state = ddzRoomActor.state
        if (state.finished || state.turnState.phase != DdzPhase.DdzPhaseBidding) {
            return DdzBidResp.newBuilder().setCode(ErrorCode.DdzInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return DdzBidResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        if (player.seat != state.turnState.currentTurnSeat) {
            return DdzBidResp.newBuilder().setCode(ErrorCode.DdzNotYourTurn).build()
        }
        val score = ddzBidReq.score
        if (!isValidBidScore(score, state.turnState.highestBid)) {
            return DdzBidResp.newBuilder().setCode(ErrorCode.DdzInvalidBid).build()
        }

        // 2. 手动操作自动解除托管并执行叫分流转
        if (player.trustee) {
            ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = false)
        }
        executeBid(ddzRoomActor, player, score, autoTrustee = false)
        return DdzBidResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：执行已校验的叫分动作（玩家手动与托管代打共用）。
     */
    suspend fun executeBid(
        ddzRoomActor: DdzRoomActor,
        player: DdzRoomPlayerState,
        bidScore: Int,
        autoTrustee: Boolean,
    ) {
        val state = ddzRoomActor.state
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
        ddzRoomActor: DdzRoomActor,
        playerId: Long,
        ddzPlayReq: DdzPlayReq,
    ): DdzPlayResp {
        // 1. 校验出牌阶段、玩家归属、当前轮次与手牌持有合法性
        val state = ddzRoomActor.state
        if (state.finished || state.turnState.phase != DdzPhase.DdzPhasePlaying) {
            return DdzPlayResp.newBuilder().setCode(ErrorCode.DdzInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return DdzPlayResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()
        if (player.seat != state.turnState.currentTurnSeat) {
            return DdzPlayResp.newBuilder().setCode(ErrorCode.DdzNotYourTurn).build()
        }

        val cards = ddzPlayReq.cardsList
        if (!ddzCardRuleManager.containsAllCards(player.handCards, cards)) {
            return DdzPlayResp.newBuilder().setCode(ErrorCode.DdzInvalidCards).build()
        }

        // 2. 结合桌面上一手牌型识别本次出牌并校验压制关系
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

        // 3. 解除托管（若已开启）并执行出牌流转
        if (player.trustee) {
            ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = false)
        }
        executePlay(ddzRoomActor, player, identifiedPattern.cards, autoTrustee = false, preIdentifiedPattern = identifiedPattern)
        return DdzPlayResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：执行已校验的出牌动作（玩家手动与托管代打共用）。
     */
    suspend fun executePlay(
        ddzRoomActor: DdzRoomActor,
        player: DdzRoomPlayerState,
        cards: List<Int>,
        autoTrustee: Boolean,
        preIdentifiedPattern: game.room.modules.ddz.model.DdzPlayPattern? = null,
    ) {
        // 1. 解析牌型、从手牌扣除打出牌张并更新炸弹倍率、桌面控制权与回放流水
        val state = ddzRoomActor.state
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

        // 2. 若手牌清空则判定春天/反春翻倍、广播最后一手并触发终局结算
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

            ddzRoomLifecycleManager.finishGame(ddzRoomActor, winnerSeat = player.seat, springType = springType)
            return
        }

        // 3. 轮转至下家、启动新一轮倒计时并广播出牌推送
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
        ddzRoomActor: DdzRoomActor,
        playerId: Long,
    ): DdzPassResp {
        // 1. 校验出牌阶段、玩家归属、当前轮次以及非自由首出约束
        val state = ddzRoomActor.state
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

        // 2. 手动操作解除托管并执行过牌流转
        if (player.trustee) {
            ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = false)
        }
        executePass(ddzRoomActor, player, autoTrustee = false)
        return DdzPassResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：执行已校验的不出/过牌动作（玩家手动与托管代打共用）。
     */
    fun executePass(
        ddzRoomActor: DdzRoomActor,
        player: DdzRoomPlayerState,
        autoTrustee: Boolean,
    ) {
        // 1. 记录过牌动作并累加连续过牌次数，判定是否触发新一轮自由出牌
        val state = ddzRoomActor.state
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

        // 2. 写入回放流水、轮转行动座位并重启下家倒计时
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

        // 3. 向全桌在线玩家广播过牌结果与新轮次标记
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
        ddzTrusteeReq: DdzTrusteeReq,
    ): DdzTrusteeResp {
        // 1. 校验房间未结束并查找对应玩家状态
        if (state.finished) {
            return DdzTrusteeResp.newBuilder().setCode(ErrorCode.DdzInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return DdzTrusteeResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound).build()

        // 2. 更新托管状态并返回生效结果
        ddzRoomTimerManager.setPlayerTrustee(state, player, enabled = ddzTrusteeReq.enabled)
        return DdzTrusteeResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setEnabled(player.trustee)
            .build()
    }

    /*
     功能：判定春天（地主胜且两农民 0 出牌）与反春（农民胜且地主仅出开局 1 手）。
     */
    fun evaluateSpringType(state: DdzRoomActorState, winnerSeat: Int): DdzSpringType {
        // 1. 定位地主座位，地主胜出时检查两农民是否全程未出牌（春天）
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
        // 2. 农民胜出时检查地主是否仅出过开局 1 手（反春）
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
        // 1. 赋予地主身份、发入三张底牌并重排地主手牌
        val turnState = state.turnState
        val landlord = state.getPlayerBySeat(landlordSeat) ?: return
        landlord.isLandlord = true
        landlord.handCards.addAll(state.bottomCards)
        val sortedHand = ddzCardRuleManager.sortCardsDescending(landlord.handCards)
        landlord.handCards.clear()
        landlord.handCards.addAll(sortedHand)

        // 2. 切换回合状态进入出牌期并清空三家叫分期最近动作展示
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

        // 3. 记录定地主回放事件、开启地主首出倒计时并广播定地主通知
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
        // 1. 构建叫分广播消息体
        val push = DdzBidPush.newBuilder()
            .setRoomId(state.roomId)
            .setSeat(seat)
            .setBidScore(bidScore)
            .setHighestBid(state.turnState.highestBid)
            .setNextTurnSeat(nextTurnSeat)
            .setTurnRemainMs(turnRemainMs)
            .setAutoTrustee(autoTrustee)
            .build()
        // 2. 向全桌在线玩家广播叫分进展
        ddzRoomLifecycleManager.broadcastToOnlinePlayers(state, push)
    }
}
