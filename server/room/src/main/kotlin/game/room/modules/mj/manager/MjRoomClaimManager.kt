package game.room.modules.mj.manager

import game.room.modules.mj.actor.MjRoomActor
import game.common.actor.Actor
import game.common.db.model.MjRecordedAction
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.proto.MjChiReq
import game.proto.MjChiResp
import game.proto.MjClaimPromptPush
import game.proto.MjClaimWindowKind
import game.proto.MjEndType
import game.proto.MjGangResp
import game.proto.MjHuResp
import game.proto.MjMeldType
import game.proto.MjPassResp
import game.proto.MjPengResp
import game.proto.MjPhase
import game.proto.MjReplayActionKind
import game.room.modules.mj.model.MjClaimOption
import game.room.modules.mj.model.MjClaimWindowState
import game.room.modules.mj.model.MjHuEvalResult
import game.room.modules.mj.model.MjMeldRecord
import game.room.modules.mj.actor.MjRoomActorId
import game.room.modules.mj.actor.MjRoomActorState
import game.room.modules.mj.model.MjSubmittedClaim

/*
 功能：吃/碰/直杠/点炮胡/抢杠胡并发响应窗口生成、优先级提前裁决、一炮多响收口与过水不胡管理器。
 */
object MjRoomClaimManager : IService {
    private val mjRuleManager: MjRuleManager
        get() = SingletonFactory.getInst(MjRuleManager::class.java)

    private val mjRoomLifecycleManager: MjRoomLifecycleManager
        get() = SingletonFactory.getInst(MjRoomLifecycleManager::class.java)

    private val mjRoomPlayManager: MjRoomPlayManager
        get() = SingletonFactory.getInst(MjRoomPlayManager::class.java)

    private val mjRoomTimerManager: MjRoomTimerManager
        get() = SingletonFactory.getInst(MjRoomTimerManager::class.java)

    /*
     功能：出牌后检测其余三家合法响应动作，若存在至少一名候选者则开启 MjPhaseClaimWindow 并调度响应倒计时。
     */
    fun tryOpenDiscardClaimWindow(
        state: MjRoomActorState,
        sourceSeat: Int,
        targetTile: Int,
        isHaiDiCandidate: Boolean,
        isDiHuCandidate: Boolean,
    ): MjClaimWindowState? {
        // 1. 逐位检查除出牌者外的三家是否可点炮胡、直杠、碰或（仅下家）吃牌
        val seat2OptionMap = LinkedHashMap<Int, MjClaimOption>(3)
        val nextSeat = (sourceSeat + 1) % 4
        for (offset in 1..3) {
            val seat = (sourceSeat + offset) % 4
            val player = state.getPlayerBySeat(seat) ?: continue
            val probeHand = ArrayList<Int>(player.handCards.size + 1)
            probeHand.addAll(player.handCards)
            probeHand.add(targetTile)

            val canHu = !player.passHuLocked && mjRuleManager.canHu(probeHand, player.melds)
            val sameCount = player.countTile(targetTile)
            val canZhiGang = state.wallRemainCount >= 1 && sameCount >= 3
            val canPeng = sameCount >= 2
            val chiOptions = if (seat == nextSeat) {
                mjRuleManager.findChiOptions(player.handCards, targetTile)
            } else {
                emptyList()
            }
            val option = MjClaimOption(
                seat = seat,
                canHu = canHu,
                canPeng = canPeng,
                canZhiGang = canZhiGang,
                chiOptions = chiOptions,
            )
            if (option.hasAnyOption) {
                seat2OptionMap[seat] = option
            }
        }
        if (seat2OptionMap.isEmpty()) {
            return null
        }

        // 2. 创建出牌响应窗口、切入 MjPhaseClaimWindow 并启动响应倒计时
        val window = MjClaimWindowState(
            windowKind = MjClaimWindowKind.MjClaimWindowDiscard,
            sourceSeat = sourceSeat,
            targetTile = targetTile,
            isHaiDiCandidate = isHaiDiCandidate,
            isDiHuCandidate = isDiHuCandidate,
            seat2OptionMap = seat2OptionMap,
        )
        state.phase = MjPhase.MjPhaseClaimWindow
        state.currentTurnSeat = -1
        state.claimWindow = window
        mjRoomTimerManager.startClaimWindowTimer(state, window)
        return window
    }

    /*
     功能：补杠前检测其余三家是否可抢杠胡，若有人可胡则开启 MjPhaseQiangGangWindow（仅开放胡/过）。
     */
    fun tryOpenQiangGangWindow(
        state: MjRoomActorState,
        sourceSeat: Int,
        targetTile: Int,
    ): MjClaimWindowState? {
        // 1. 逐位检查除补杠者外的三家是否可抢杠胡（遵守过水不胡锁定）
        val seat2OptionMap = LinkedHashMap<Int, MjClaimOption>(3)
        for (offset in 1..3) {
            val seat = (sourceSeat + offset) % 4
            val player = state.getPlayerBySeat(seat) ?: continue
            val probeHand = ArrayList<Int>(player.handCards.size + 1)
            probeHand.addAll(player.handCards)
            probeHand.add(targetTile)

            val canHu = !player.passHuLocked && mjRuleManager.canHu(probeHand, player.melds)
            if (canHu) {
                seat2OptionMap[seat] = MjClaimOption(
                    seat = seat,
                    canHu = true,
                    canPeng = false,
                    canZhiGang = false,
                    chiOptions = emptyList(),
                )
            }
        }
        if (seat2OptionMap.isEmpty()) {
            return null
        }

        // 2. 创建抢杠胡响应窗口、切入 MjPhaseQiangGangWindow 并启动响应倒计时
        val window = MjClaimWindowState(
            windowKind = MjClaimWindowKind.MjClaimWindowQiangGang,
            sourceSeat = sourceSeat,
            targetTile = targetTile,
            isHaiDiCandidate = false,
            isDiHuCandidate = false,
            seat2OptionMap = seat2OptionMap,
        )
        state.phase = MjPhase.MjPhaseQiangGangWindow
        state.currentTurnSeat = -1
        state.claimWindow = window
        mjRoomTimerManager.startClaimWindowTimer(state, window)
        return window
    }

    /*
     功能：向响应窗口内的每名在线候选玩家私发其专属的 MjClaimPromptPush（防透视，不泄露他家候选操作）。
     */
    fun pushClaimPrompts(state: MjRoomActorState, window: MjClaimWindowState) {
        // 1. 获取当前响应窗口剩余毫秒数并遍历全部候选座位
        val remainMs = window.remainingWindowMillis()
        for ((seat, option) in window.seat2OptionMap) {
            val player = state.getPlayerBySeat(seat) ?: continue
            if (!player.online) {
                continue
            }
            // 2. 为每位在线候选者构建并私发专属响应提示包
            val promptPush = MjClaimPromptPush.newBuilder()
                .setRoomId(state.roomId)
                .setWindowKind(window.windowKind)
                .setSourceSeat(window.sourceSeat)
                .setTargetTile(window.targetTile)
                .setRemainMs(remainMs)
                .setCanHu(option.canHu)
                .setCanPeng(option.canPeng)
                .setCanZhiGang(option.canZhiGang)
                .addAllChiOptions(option.toChiOptionProtos())
                .build()
            mjRoomLifecycleManager.postGamePushToPlayer(player, promptPush)
        }
    }

    /*
     功能：处理响应窗口中的吃牌请求。
     */
    fun handleChi(
        mjRoomActor: MjRoomActor,
        playerId: Long,
        mjChiReq: MjChiReq,
    ): MjChiResp {
        // 1. 校验响应窗口阶段、玩家候选资格及提交的两张手牌组合合法性
        val state = mjRoomActor.state
        val window = state.claimWindow
        if (state.finished || state.phase != MjPhase.MjPhaseClaimWindow || window == null) {
            return MjChiResp.newBuilder().setCode(ErrorCode.MjInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return MjChiResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        val option = window.seat2OptionMap[player.seat]
        if (option == null || player.seat in window.seat2SubmittedMap) {
            return MjChiResp.newBuilder().setCode(ErrorCode.MjCannotChi).build()
        }
        val pairNormalized = if (mjChiReq.handTile1 <= mjChiReq.handTile2) {
            mjChiReq.handTile1 to mjChiReq.handTile2
        } else {
            mjChiReq.handTile2 to mjChiReq.handTile1
        }
        if (pairNormalized !in option.chiOptions) {
            return MjChiResp.newBuilder().setCode(ErrorCode.MjCannotChi).build()
        }

        // 2. 提交吃牌表态并即时评估窗口裁决
        submitClaimAndEvaluate(
            mjRoomActor = mjRoomActor,
            claim = MjSubmittedClaim(
                seat = player.seat,
                actionType = MjSubmittedClaim.ACTION_CHI,
                handTile1 = pairNormalized.first,
                handTile2 = pairNormalized.second,
                autoTrustee = false,
            ),
        )
        return MjChiResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理响应窗口中的碰牌请求。
     */
    fun handlePeng(
        mjRoomActor: MjRoomActor,
        playerId: Long,
    ): MjPengResp {
        // 1. 校验响应窗口阶段、玩家归属与未重复提交的碰牌资格
        val state = mjRoomActor.state
        val window = state.claimWindow
        if (state.finished || state.phase != MjPhase.MjPhaseClaimWindow || window == null) {
            return MjPengResp.newBuilder().setCode(ErrorCode.MjInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return MjPengResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        val option = window.seat2OptionMap[player.seat]
        if (option == null || !option.canPeng || player.seat in window.seat2SubmittedMap) {
            return MjPengResp.newBuilder().setCode(ErrorCode.MjCannotPeng).build()
        }

        // 2. 提交碰牌表态并即时评估窗口裁决
        submitClaimAndEvaluate(
            mjRoomActor = mjRoomActor,
            claim = MjSubmittedClaim(
                seat = player.seat,
                actionType = MjSubmittedClaim.ACTION_PENG,
                autoTrustee = false,
            ),
        )
        return MjPengResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理响应窗口中的直杠请求。
     */
    fun handleZhiGang(
        mjRoomActor: MjRoomActor,
        playerId: Long,
    ): MjGangResp {
        // 1. 校验响应窗口阶段、玩家归属与直杠候选资格
        val state = mjRoomActor.state
        val window = state.claimWindow
        if (state.finished || state.phase != MjPhase.MjPhaseClaimWindow || window == null) {
            return MjGangResp.newBuilder().setCode(ErrorCode.MjInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return MjGangResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        val option = window.seat2OptionMap[player.seat]
        if (option == null || !option.canZhiGang || player.seat in window.seat2SubmittedMap) {
            return MjGangResp.newBuilder().setCode(ErrorCode.MjCannotGang).build()
        }

        // 2. 提交直杠表态并即时评估窗口裁决
        submitClaimAndEvaluate(
            mjRoomActor = mjRoomActor,
            claim = MjSubmittedClaim(
                seat = player.seat,
                actionType = MjSubmittedClaim.ACTION_ZHI_GANG,
                autoTrustee = false,
            ),
        )
        return MjGangResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理响应窗口（点炮胡或抢杠胡）中的胡牌请求。
     */
    fun handleClaimHu(
        mjRoomActor: MjRoomActor,
        playerId: Long,
    ): MjHuResp {
        // 1. 校验处于点炮或抢杠胡响应窗口且该玩家具备未提交的胡牌资格
        val state = mjRoomActor.state
        val window = state.claimWindow
        val inClaimPhase = state.phase == MjPhase.MjPhaseClaimWindow || state.phase == MjPhase.MjPhaseQiangGangWindow
        if (state.finished || !inClaimPhase || window == null) {
            return MjHuResp.newBuilder().setCode(ErrorCode.MjInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return MjHuResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        val option = window.seat2OptionMap[player.seat]
        if (option == null || !option.canHu || player.seat in window.seat2SubmittedMap) {
            return MjHuResp.newBuilder().setCode(ErrorCode.MjCannotHu).build()
        }

        // 2. 提交胡牌表态并触发优先级评估
        submitClaimAndEvaluate(
            mjRoomActor = mjRoomActor,
            claim = MjSubmittedClaim(
                seat = player.seat,
                actionType = MjSubmittedClaim.ACTION_HU,
                autoTrustee = false,
            ),
        )
        return MjHuResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理响应窗口中的过牌请求（若具备胡牌资格则激活本巡过水不胡锁定）。
     */
    fun handlePass(
        mjRoomActor: MjRoomActor,
        playerId: Long,
    ): MjPassResp {
        // 1. 校验处于有效响应窗口且该玩家尚未表态
        val state = mjRoomActor.state
        val window = state.claimWindow
        val inClaimPhase = state.phase == MjPhase.MjPhaseClaimWindow || state.phase == MjPhase.MjPhaseQiangGangWindow
        if (state.finished || !inClaimPhase || window == null) {
            return MjPassResp.newBuilder().setCode(ErrorCode.MjCannotPass).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return MjPassResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        val option = window.seat2OptionMap[player.seat]
        if (option == null || player.seat in window.seat2SubmittedMap) {
            return MjPassResp.newBuilder().setCode(ErrorCode.MjCannotPass).build()
        }

        // 2. 提交过牌表态并即时评估窗口裁决
        submitClaimAndEvaluate(
            mjRoomActor = mjRoomActor,
            claim = MjSubmittedClaim(
                seat = player.seat,
                actionType = MjSubmittedClaim.ACTION_PASS,
                autoTrustee = false,
            ),
        )
        return MjPassResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：记录某候选座位提交的表态（支持手动或托管/超时自动提交），并即时评估是否可零多余等待提前裁决。
     */
    fun submitClaimAndEvaluate(
        mjRoomActor: MjRoomActor,
        claim: MjSubmittedClaim,
    ) {
        // 1. 校验响应窗口有效性以及该座位属于未表态候选者
        val state = mjRoomActor.state
        val window = state.claimWindow ?: return
        if (state.finished || claim.seat !in window.seat2OptionMap || claim.seat in window.seat2SubmittedMap) {
            return
        }

        // 2. 若弃胡则开启过水不胡锁定，记录提交表态并尝试提前裁决
        val option = window.seat2OptionMap.getValue(claim.seat)
        if (claim.actionType == MjSubmittedClaim.ACTION_PASS && option.canHu) {
            state.getPlayerBySeat(claim.seat)?.passHuLocked = true
        }
        window.seat2SubmittedMap[claim.seat] = claim

        tryResolveWindow(mjRoomActor, window)
    }

    /*
     功能：根据未表态玩家可能达到的最高优先级与已提交表态，判定是否已满足提前裁决条件并落地执行。
     */
    fun tryResolveWindow(
        mjRoomActor: MjRoomActor,
        window: MjClaimWindowState,
    ): Boolean {
        val state = mjRoomActor.state
        if (state.finished || state.claimWindow !== window) {
            return false
        }

        val pendingSeats = window.pendingSeats()
        val anyPendingCanHu = pendingSeats.any { seat ->
            window.seat2OptionMap[seat]?.canHu == true
        }
        val submittedHuClaims = window.seat2SubmittedMap.values.filter {
            it.actionType == MjSubmittedClaim.ACTION_HU
        }

        // 1. 有人胡牌：只要所有可胡者均已表态，立即触发单响/一炮多响/抢杠胡结算，不等任何碰/吃玩家
        if (submittedHuClaims.isNotEmpty()) {
            if (anyPendingCanHu) {
                return false
            }
            resolveHuClaims(mjRoomActor, window, submittedHuClaims)
            return true
        }

        // 2. 尚无胡牌但仍有可胡者未表态，必须继续等待
        if (anyPendingCanHu) {
            return false
        }

        // 3. 已无任何可胡者待表态：比较已提交最高非过优先级与剩余未表态最高非胡优先级
        val bestNonPassClaim = window.seat2SubmittedMap.values
            .filter { it.priority > 0 }
            .maxByOrNull { it.priority }
        val maxPendingNonHuPriority = pendingSeats
            .mapNotNull { seat -> window.seat2OptionMap[seat]?.maxNonHuPriority }
            .maxOrNull() ?: 0

        if (bestNonPassClaim != null && bestNonPassClaim.priority >= maxPendingNonHuPriority) {
            resolveNonHuClaim(mjRoomActor, window, bestNonPassClaim)
            return true
        }

        if (pendingSeats.isEmpty()) {
            resolveAllPassed(mjRoomActor, window)
            return true
        }
        return false
    }

    private fun resolveHuClaims(
        mjRoomActor: MjRoomActor,
        window: MjClaimWindowState,
        huClaims: List<MjSubmittedClaim>,
    ) {
        // 1. 关闭响应窗口与倒计时，按逆时针顺序整理胡牌玩家并从放炮/补杠方移除目标牌
        val state = mjRoomActor.state
        state.claimWindow = null
        state.cancelTurnTimer()

        val isQiangGang = window.windowKind == MjClaimWindowKind.MjClaimWindowQiangGang
        val orderedHuClaims = huClaims.sortedBy { claim ->
            (claim.seat - window.sourceSeat + 4) % 4
        }

        if (isQiangGang) {
            // 抢杠胡成立：从补杠者手中移除该第 4 张牌，原明碰保持不变
            state.getPlayerBySeat(window.sourceSeat)?.removeTiles(listOf(window.targetTile))
        } else {
            // 点炮胡：从放炮者牌河弹出被胡的目标牌
            val sourcePlayer = state.getPlayerBySeat(window.sourceSeat)
            if (sourcePlayer != null && sourcePlayer.discards.lastOrNull() == window.targetTile) {
                sourcePlayer.discards.removeAt(sourcePlayer.discards.size - 1)
            }
        }

        // 2. 逐位为胡牌玩家补入胡张、评估番型并写入回放胡牌动作
        val winnerSeat2EvalMap = LinkedHashMap<Int, MjHuEvalResult>(orderedHuClaims.size)
        for (claim in orderedHuClaims) {
            val winnerPlayer = state.getPlayerBySeat(claim.seat) ?: continue
            winnerPlayer.addTile(window.targetTile, markAsDrawn = false)
            val evalResult = mjRuleManager.evaluateHu(
                handCardsWithWinTile = winnerPlayer.handCards,
                melds = winnerPlayer.melds,
                maxMultiplier = state.maxMultiplier,
                isZiMo = false,
                isGangShangKaiHua = false,
                isQiangGangHu = isQiangGang,
                isHaiDiLaoYue = window.isHaiDiCandidate,
                isTianHu = false,
                isDiHu = window.isDiHuCandidate && winnerPlayer.seat != state.dealerSeat,
            ) ?: continue
            winnerSeat2EvalMap[winnerPlayer.seat] = evalResult
            state.replayActions.add(
                MjRecordedAction(
                    kind = MjReplayActionKind.MjReplayHu_VALUE,
                    seat = winnerPlayer.seat,
                    tile = window.targetTile,
                    fromSeat = window.sourceSeat,
                    autoTrustee = claim.autoTrustee,
                    wallRemainAfter = state.wallRemainCount,
                ),
            )
        }

        // 3. 判定终局类型（抢杠胡 / 一炮多响 / 点炮单响）并触发结算
        val endType = when {
            isQiangGang -> {
                MjEndType.MjEndQiangGangHu
            }
            winnerSeat2EvalMap.size > 1 -> {
                MjEndType.MjEndDianPaoMulti
            }
            else -> {
                MjEndType.MjEndDianPaoSingle
            }
        }

        mjRoomLifecycleManager.finishGame(
            mjRoomActor = mjRoomActor,
            endType = endType,
            loserSeat = window.sourceSeat,
            winningTile = window.targetTile,
            winnerSeat2EvalMap = winnerSeat2EvalMap,
        )
    }

    private fun resolveNonHuClaim(
        mjRoomActor: MjRoomActor,
        window: MjClaimWindowState,
        claim: MjSubmittedClaim,
    ) {
        // 1. 关闭响应窗口与倒计时，标记已发生副露并从出牌方牌河收回目标牌
        val state = mjRoomActor.state
        state.claimWindow = null
        state.cancelTurnTimer()
        state.anyMeldOccurred = true
        state.lastWallTileDrawnFlag = false

        val actorPlayer = state.getPlayerBySeat(claim.seat) ?: return
        val sourcePlayer = state.getPlayerBySeat(window.sourceSeat)
        if (sourcePlayer != null && sourcePlayer.discards.lastOrNull() == window.targetTile) {
            sourcePlayer.discards.removeAt(sourcePlayer.discards.size - 1)
        }

        // 2. 按直杠/碰/吃分别扣手牌、记录副露与回放流水，并推动杠尾补摸或切入等待出牌
        when (claim.actionType) {
            MjSubmittedClaim.ACTION_ZHI_GANG -> {
                val removeList = listOf(window.targetTile, window.targetTile, window.targetTile)
                if (!actorPlayer.removeTiles(removeList)) {
                    return
                }
                val meldTiles = listOf(window.targetTile, window.targetTile, window.targetTile, window.targetTile)
                val meldRecord = MjMeldRecord(
                    meldType = MjMeldType.MjMeldZhiGang,
                    targetTile = window.targetTile,
                    tiles = meldTiles,
                    fromSeat = window.sourceSeat,
                )
                actorPlayer.melds.add(meldRecord)
                actorPlayer.drawnTile = -1

                state.replayActions.add(
                    MjRecordedAction(
                        kind = MjReplayActionKind.MjReplayZhiGang_VALUE,
                        seat = actorPlayer.seat,
                        tile = window.targetTile,
                        meldTiles = meldTiles,
                        fromSeat = window.sourceSeat,
                        wallRemainAfter = state.wallRemainCount,
                    ),
                )
                mjRoomPlayManager.pushMeldToAllPlayers(state, actorPlayer, meldRecord, turnRemainMs = 0L)
                mjRoomPlayManager.advanceToDraw(mjRoomActor, targetSeat = actorPlayer.seat, fromTail = true)
            }
            MjSubmittedClaim.ACTION_PENG -> {
                val removeList = listOf(window.targetTile, window.targetTile)
                if (!actorPlayer.removeTiles(removeList)) {
                    return
                }
                val meldTiles = listOf(window.targetTile, window.targetTile, window.targetTile)
                val meldRecord = MjMeldRecord(
                    meldType = MjMeldType.MjMeldPeng,
                    targetTile = window.targetTile,
                    tiles = meldTiles,
                    fromSeat = window.sourceSeat,
                )
                actorPlayer.melds.add(meldRecord)
                actorPlayer.drawnTile = -1

                state.phase = MjPhase.MjPhaseWaitDiscard
                state.currentTurnSeat = actorPlayer.seat
                state.gangDrawFlag = false

                state.replayActions.add(
                    MjRecordedAction(
                        kind = MjReplayActionKind.MjReplayPeng_VALUE,
                        seat = actorPlayer.seat,
                        tile = window.targetTile,
                        meldTiles = meldTiles,
                        fromSeat = window.sourceSeat,
                        wallRemainAfter = state.wallRemainCount,
                    ),
                )
                val remainMs = mjRoomTimerManager.scheduleDiscardTurn(state)
                mjRoomPlayManager.pushMeldToAllPlayers(state, actorPlayer, meldRecord, turnRemainMs = remainMs)
            }
            MjSubmittedClaim.ACTION_CHI -> {
                val removeList = listOf(claim.handTile1, claim.handTile2)
                if (!actorPlayer.removeTiles(removeList)) {
                    return
                }
                val meldTiles = listOf(claim.handTile1, claim.handTile2, window.targetTile).sorted()
                val meldRecord = MjMeldRecord(
                    meldType = MjMeldType.MjMeldChi,
                    targetTile = window.targetTile,
                    tiles = meldTiles,
                    fromSeat = window.sourceSeat,
                )
                actorPlayer.melds.add(meldRecord)
                actorPlayer.drawnTile = -1

                state.phase = MjPhase.MjPhaseWaitDiscard
                state.currentTurnSeat = actorPlayer.seat
                state.gangDrawFlag = false

                state.replayActions.add(
                    MjRecordedAction(
                        kind = MjReplayActionKind.MjReplayChi_VALUE,
                        seat = actorPlayer.seat,
                        tile = window.targetTile,
                        meldTiles = meldTiles,
                        fromSeat = window.sourceSeat,
                        wallRemainAfter = state.wallRemainCount,
                    ),
                )
                val remainMs = mjRoomTimerManager.scheduleDiscardTurn(state)
                mjRoomPlayManager.pushMeldToAllPlayers(state, actorPlayer, meldRecord, turnRemainMs = remainMs)
            }
            else -> {
                resolveAllPassed(mjRoomActor, window)
            }
        }
    }

    private fun resolveAllPassed(
        mjRoomActor: MjRoomActor,
        window: MjClaimWindowState,
    ) {
        // 1. 清空响应窗口并取消倒计时
        val state = mjRoomActor.state
        state.claimWindow = null
        state.cancelTurnTimer()

        // 2. 抢杠窗口全过则继续完成补杠尾摸，出牌窗口全过则轮转下家正常摸牌
        if (window.windowKind == MjClaimWindowKind.MjClaimWindowQiangGang) {
            val sourcePlayer = state.getPlayerBySeat(window.sourceSeat) ?: return
            mjRoomPlayManager.completeBuGangAndDrawTail(mjRoomActor, sourcePlayer, window.targetTile)
        } else {
            val nextSeat = (window.sourceSeat + 1) % 4
            mjRoomPlayManager.advanceToDraw(mjRoomActor, targetSeat = nextSeat, fromTail = false)
        }
    }
}
