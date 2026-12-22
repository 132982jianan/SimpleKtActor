package game.room.modules.mj.manager

import game.room.modules.mj.actor.MjRoomActor
import game.common.actor.Actor
import game.common.db.model.MjRecordedAction
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.proto.MjDiscardPush
import game.proto.MjDiscardReq
import game.proto.MjDiscardResp
import game.proto.MjDrawPush
import game.proto.MjEndType
import game.proto.MjGangReq
import game.proto.MjGangResp
import game.proto.MjHuResp
import game.proto.MjMeldPush
import game.proto.MjMeldType
import game.proto.MjPhase
import game.proto.MjReplayActionKind
import game.proto.MjTrusteeReq
import game.proto.MjTrusteeResp
import game.room.modules.mj.model.MjMeldRecord
import game.room.modules.mj.actor.MjRoomActorId
import game.room.modules.mj.actor.MjRoomActorState
import game.room.modules.mj.model.MjRoomPlayerState

/*
 功能：经典大众麻将摸牌、出牌、暗杠、补杠、自摸、流局判定与托管状态切换管理器。
 */
object MjRoomPlayManager : IService {
    private val mjRuleManager: MjRuleManager
        get() = SingletonFactory.getInst(MjRuleManager::class.java)

    private val mjRoomLifecycleManager: MjRoomLifecycleManager
        get() = SingletonFactory.getInst(MjRoomLifecycleManager::class.java)

    private val mjRoomClaimManager: MjRoomClaimManager
        get() = SingletonFactory.getInst(MjRoomClaimManager::class.java)

    private val mjRoomTimerManager: MjRoomTimerManager
        get() = SingletonFactory.getInst(MjRoomTimerManager::class.java)

    /*
     功能：校验玩家当前出牌期是否具备自摸胡牌资格（仅限庄家起手或本人刚摸牌后，吃/碰后不可直接自摸）。
     */
    fun canPlayerSelfHuNow(state: MjRoomActorState, player: MjRoomPlayerState): Boolean {
        // 1. 校验当前处于本人出牌期且满足庄家起手或本回合刚摸牌条件
        if (state.phase != MjPhase.MjPhaseWaitDiscard || state.currentTurnSeat != player.seat) {
            return false
        }
        val isDealerFirstTurn = player.seat == state.dealerSeat &&
            state.totalDiscardCount == 0 &&
            !state.anyMeldOccurred &&
            player.discardCount == 0
        val hasDrawnThisTurn = player.drawnTile >= 0
        if (!isDealerFirstTurn && !hasDrawnThisTurn) {
            return false
        }
        // 2. 调用规则引擎判断当前手牌与副露是否成胡
        return mjRuleManager.canHu(player.handCards, player.melds)
    }

    /*
     功能：处理玩家手动出牌请求。
     */
    fun handleDiscard(
        mjRoomActor: MjRoomActor,
        playerId: Long,
        mjDiscardReq: MjDiscardReq,
    ): MjDiscardResp {
        // 1. 校验等待出牌阶段、玩家归属、当前轮次与手牌持有合法性
        val state = mjRoomActor.state
        if (state.finished || state.phase != MjPhase.MjPhaseWaitDiscard) {
            return MjDiscardResp.newBuilder().setCode(ErrorCode.MjInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return MjDiscardResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        if (state.currentTurnSeat != player.seat) {
            return MjDiscardResp.newBuilder().setCode(ErrorCode.MjNotYourTurn).build()
        }
        val tile = mjDiscardReq.tile
        if (!mjRuleManager.isValidTile(tile) || player.countTile(tile) <= 0) {
            return MjDiscardResp.newBuilder().setCode(ErrorCode.MjTileNotInHand).build()
        }

        // 2. 执行出牌状态流转并返回成功
        executeDiscard(mjRoomActor, player, tile = tile, autoTrustee = false)
        return MjDiscardResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：执行指定座位的出牌动作（手动或托管代打共用），并触发响应窗口检测或轮转下家摸牌。
     */
    fun executeDiscard(
        mjRoomActor: MjRoomActor,
        player: MjRoomPlayerState,
        tile: Int,
        autoTrustee: Boolean,
    ) {
        // 1. 校验出牌阶段并从手牌移除目标牌，更新牌河、海底/地胡标记与回放流水
        val state = mjRoomActor.state
        if (state.finished || state.phase != MjPhase.MjPhaseWaitDiscard) {
            return
        }
        if (!player.removeTiles(listOf(tile))) {
            return
        }
        player.drawnTile = -1
        player.passHuLocked = false
        player.discardCount += 1
        player.discards.add(tile)

        state.lastDiscardSeat = player.seat
        state.lastDiscardTile = tile
        state.totalDiscardCount += 1
        state.gangDrawFlag = false

        val isHaiDiCandidate = state.lastWallTileDrawnFlag && state.wallRemainCount == 0
        val isDiHuCandidate = state.totalDiscardCount == 1 &&
            !state.anyMeldOccurred &&
            player.seat == state.dealerSeat
        state.lastWallTileDrawnFlag = false

        state.replayActions.add(
            MjRecordedAction(
                kind = MjReplayActionKind.MjReplayDiscard_VALUE,
                seat = player.seat,
                tile = tile,
                autoTrustee = autoTrustee,
                wallRemainAfter = state.wallRemainCount,
            ),
        )

        // 2. 检测他家吃/碰/杠/点炮胡响应窗口，若有候选者则广播出牌并私发响应提示
        val openedWindow = mjRoomClaimManager.tryOpenDiscardClaimWindow(
            state = state,
            sourceSeat = player.seat,
            targetTile = tile,
            isHaiDiCandidate = isHaiDiCandidate,
            isDiHuCandidate = isDiHuCandidate,
        )
        if (openedWindow != null) {
            val remainMs = openedWindow.remainingWindowMillis()
            val discardPush = MjDiscardPush.newBuilder()
                .setRoomId(state.roomId)
                .setSeat(player.seat)
                .setTile(tile)
                .setSeatHandCount(player.handCards.size)
                .setAutoTrustee(autoTrustee)
                .setNextTurnSeat(-1)
                .setTurnRemainMs(remainMs)
                .build()
            mjRoomLifecycleManager.broadcastToOnlinePlayers(state, discardPush)
            mjRoomClaimManager.pushClaimPrompts(state, openedWindow)
            return
        }

        // 3. 无人可响应时直接广播出牌并轮转下家摸牌
        val nextSeat = (player.seat + 1) % 4
        val discardPush = MjDiscardPush.newBuilder()
            .setRoomId(state.roomId)
            .setSeat(player.seat)
            .setTile(tile)
            .setSeatHandCount(player.handCards.size)
            .setAutoTrustee(autoTrustee)
            .setNextTurnSeat(if (state.wallRemainCount > 0) nextSeat else -1)
            .setTurnRemainMs(0L)
            .build()
        mjRoomLifecycleManager.broadcastToOnlinePlayers(state, discardPush)

        advanceToDraw(mjRoomActor, targetSeat = nextSeat, fromTail = false)
    }

    /*
     功能：处理出牌期的暗杠或补杠请求（响应期的直杠由 MjRoomClaimManager 处理）。
     */
    fun handleSelfGang(
        mjRoomActor: MjRoomActor,
        playerId: Long,
        mjGangReq: MjGangReq,
    ): MjGangResp {
        val state = mjRoomActor.state
        if (state.finished || state.phase != MjPhase.MjPhaseWaitDiscard) {
            return MjGangResp.newBuilder().setCode(ErrorCode.MjInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return MjGangResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        if (state.currentTurnSeat != player.seat) {
            return MjGangResp.newBuilder().setCode(ErrorCode.MjNotYourTurn).build()
        }
        if (state.wallRemainCount <= 0) {
            return MjGangResp.newBuilder().setCode(ErrorCode.MjCannotGang).build()
        }
        val tile = mjGangReq.tile
        if (!mjRuleManager.isValidTile(tile)) {
            return MjGangResp.newBuilder().setCode(ErrorCode.MjCannotGang).build()
        }

        // 1. 暗杠：手中持有 4 张同牌
        if (player.countTile(tile) == 4) {
            executeAnGang(mjRoomActor, player, tile)
            return MjGangResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        }

        // 2. 补杠：已有明碰且手中持有第 4 张同牌
        val hasPengMeld = player.melds.any {
            it.meldType == MjMeldType.MjMeldPeng && it.targetTile == tile
        }
        if (hasPengMeld && player.countTile(tile) >= 1) {
            val openedQiangGangWindow = mjRoomClaimManager.tryOpenQiangGangWindow(
                state = state,
                sourceSeat = player.seat,
                targetTile = tile,
            )
            if (openedQiangGangWindow != null) {
                mjRoomClaimManager.pushClaimPrompts(state, openedQiangGangWindow)
            } else {
                completeBuGangAndDrawTail(mjRoomActor, player, tile)
            }
            return MjGangResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        }

        return MjGangResp.newBuilder().setCode(ErrorCode.MjCannotGang).build()
    }

    /*
     功能：执行暗杠并从牌尾补摸 1 张牌。
     */
    fun executeAnGang(
        mjRoomActor: MjRoomActor,
        player: MjRoomPlayerState,
        tile: Int,
    ) {
        // 1. 从暗手牌扣除 4 张同牌，添加暗杠副露并写入回放动作
        val state = mjRoomActor.state
        val gangTiles = listOf(tile, tile, tile, tile)
        if (!player.removeTiles(gangTiles)) {
            return
        }
        player.drawnTile = -1
        state.anyMeldOccurred = true
        state.lastWallTileDrawnFlag = false

        val meldRecord = MjMeldRecord(
            meldType = MjMeldType.MjMeldAnGang,
            targetTile = tile,
            tiles = gangTiles,
            fromSeat = player.seat,
        )
        player.melds.add(meldRecord)

        state.replayActions.add(
            MjRecordedAction(
                kind = MjReplayActionKind.MjReplayAnGang_VALUE,
                seat = player.seat,
                tile = tile,
                meldTiles = gangTiles,
                fromSeat = player.seat,
                wallRemainAfter = state.wallRemainCount,
            ),
        )

        // 2. 按视角推送暗杠副露并从牌尾为杠牌者补摸 1 张
        pushMeldToAllPlayers(state, actorPlayer = player, meldRecord = meldRecord, turnRemainMs = 0L)
        advanceToDraw(mjRoomActor, targetSeat = player.seat, fromTail = true)
    }

    /*
     功能：无人抢杠胡时确认补杠成立，升级明碰副露为补杠并从牌尾补摸 1 张牌。
     */
    fun completeBuGangAndDrawTail(
        mjRoomActor: MjRoomActor,
        player: MjRoomPlayerState,
        tile: Int,
    ) {
        // 1. 定位对应明碰并扣除手中第 4 张牌，将原副露升级为补杠并记录回放
        val state = mjRoomActor.state
        val pengIndex = player.melds.indexOfFirst {
            it.meldType == MjMeldType.MjMeldPeng && it.targetTile == tile
        }
        if (pengIndex < 0 || !player.removeTiles(listOf(tile))) {
            return
        }
        player.drawnTile = -1
        state.anyMeldOccurred = true
        state.lastWallTileDrawnFlag = false

        val oldPeng = player.melds[pengIndex]
        val gangTiles = listOf(tile, tile, tile, tile)
        val upgradedMeld = MjMeldRecord(
            meldType = MjMeldType.MjMeldBuGang,
            targetTile = tile,
            tiles = gangTiles,
            fromSeat = oldPeng.fromSeat,
        )
        player.melds[pengIndex] = upgradedMeld

        state.replayActions.add(
            MjRecordedAction(
                kind = MjReplayActionKind.MjReplayBuGang_VALUE,
                seat = player.seat,
                tile = tile,
                meldTiles = gangTiles,
                fromSeat = oldPeng.fromSeat,
                wallRemainAfter = state.wallRemainCount,
            ),
        )

        // 2. 广播补杠落定并从牌尾为该玩家补摸 1 张
        pushMeldToAllPlayers(state, actorPlayer = player, meldRecord = upgradedMeld, turnRemainMs = 0L)
        advanceToDraw(mjRoomActor, targetSeat = player.seat, fromTail = true)
    }

    /*
     功能：处理出牌期的自摸胡牌请求。
     */
    fun handleSelfHu(
        mjRoomActor: MjRoomActor,
        playerId: Long,
    ): MjHuResp {
        // 1. 校验出牌阶段、玩家归属、当前轮次与自摸胡资格
        val state = mjRoomActor.state
        if (state.finished || state.phase != MjPhase.MjPhaseWaitDiscard) {
            return MjHuResp.newBuilder().setCode(ErrorCode.MjInvalidPhase).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return MjHuResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        if (state.currentTurnSeat != player.seat) {
            return MjHuResp.newBuilder().setCode(ErrorCode.MjNotYourTurn).build()
        }
        if (!canPlayerSelfHuNow(state, player)) {
            return MjHuResp.newBuilder().setCode(ErrorCode.MjCannotHu).build()
        }

        // 2. 执行自摸胡结算并返回成功
        executeSelfHu(mjRoomActor, player, autoTrustee = false)
        return MjHuResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：执行自摸胡牌结算（手动或托管自动自摸共用）。
     */
    fun executeSelfHu(
        mjRoomActor: MjRoomActor,
        player: MjRoomPlayerState,
        autoTrustee: Boolean,
    ) {
        // 1. 判定天胡、地胡、杠上开花与海底捞月等时机番条件并计算最优番型
        val state = mjRoomActor.state
        val isTianHu = player.seat == state.dealerSeat &&
            state.totalDiscardCount == 0 &&
            !state.anyMeldOccurred &&
            player.discardCount == 0
        val isDiHu = !isTianHu &&
            player.seat != state.dealerSeat &&
            !state.anyMeldOccurred &&
            player.drawCount == 1 &&
            player.discardCount == 0
        val isGangShangKaiHua = state.gangDrawFlag
        val isHaiDiLaoYue = state.lastWallTileDrawnFlag && state.wallRemainCount == 0

        val evalResult = mjRuleManager.evaluateHu(
            handCardsWithWinTile = player.handCards,
            melds = player.melds,
            maxMultiplier = state.maxMultiplier,
            isZiMo = true,
            isGangShangKaiHua = isGangShangKaiHua,
            isQiangGangHu = false,
            isHaiDiLaoYue = isHaiDiLaoYue,
            isTianHu = isTianHu,
            isDiHu = isDiHu,
        ) ?: return

        // 2. 写入自摸回放动作并触发终局结算流程
        val winningTile = if (player.drawnTile >= 0) {
            player.drawnTile
        } else {
            player.handCards.lastOrNull() ?: -1
        }
        state.replayActions.add(
            MjRecordedAction(
                kind = MjReplayActionKind.MjReplayHu_VALUE,
                seat = player.seat,
                tile = winningTile,
                fromSeat = player.seat,
                autoTrustee = autoTrustee,
                wallRemainAfter = state.wallRemainCount,
            ),
        )

        mjRoomLifecycleManager.finishGame(
            mjRoomActor = mjRoomActor,
            endType = MjEndType.MjEndZiMo,
            loserSeat = -1,
            winningTile = winningTile,
            winnerSeat2EvalMap = mapOf(player.seat to evalResult),
        )
    }

    /*
     功能：轮转至目标座位摸牌（正常从牌头摸，杠后从牌尾补摸）；若牌墙已空则立即触发荒庄流局。
     */
    fun advanceToDraw(
        mjRoomActor: MjRoomActor,
        targetSeat: Int,
        fromTail: Boolean,
    ) {
        // 1. 按需从牌头或牌尾摸牌，若牌墙耗尽则记录荒庄流局并结束对局
        val state = mjRoomActor.state
        if (state.finished) {
            return
        }
        val drawnTile = if (fromTail) {
            state.drawFromTail()
        } else {
            state.drawFromHead()
        }
        if (drawnTile == null) {
            state.replayActions.add(
                MjRecordedAction(
                    kind = MjReplayActionKind.MjReplayLiuju_VALUE,
                    seat = -1,
                    tile = -1,
                    wallRemainAfter = 0,
                ),
            )
            mjRoomLifecycleManager.finishGame(
                mjRoomActor = mjRoomActor,
                endType = MjEndType.MjEndDraw,
                loserSeat = -1,
                winningTile = -1,
                winnerSeat2EvalMap = emptyMap(),
            )
            return
        }

        // 2. 将摸到的牌加入目标玩家手牌，切入等待出牌阶段并记录回放摸牌流水
        val targetPlayer = state.getPlayerBySeat(targetSeat) ?: return
        targetPlayer.addTile(drawnTile, markAsDrawn = true)
        targetPlayer.passHuLocked = false
        targetPlayer.drawCount += 1

        state.phase = MjPhase.MjPhaseWaitDiscard
        state.currentTurnSeat = targetSeat
        state.claimWindow = null
        state.gangDrawFlag = fromTail
        state.lastWallTileDrawnFlag = state.wallRemainCount == 0

        state.replayActions.add(
            MjRecordedAction(
                kind = if (fromTail) {
                    MjReplayActionKind.MjReplayDrawTail_VALUE
                } else {
                    MjReplayActionKind.MjReplayDraw_VALUE
                },
                seat = targetSeat,
                tile = drawnTile,
                wallRemainAfter = state.wallRemainCount,
            ),
        )

        // 3. 开启出牌倒计时、计算摸牌者的暗杠/补杠/自摸提示并按防透视视角推送全桌
        val turnRemainMs = mjRoomTimerManager.scheduleDiscardTurn(state)
        val selfAnGangTiles = mjRuleManager.findSelfAnGangTiles(targetPlayer.handCards, state.wallRemainCount)
        val selfBuGangTiles = mjRuleManager.findSelfBuGangTiles(
            targetPlayer.handCards,
            targetPlayer.melds,
            state.wallRemainCount,
        )
        val canSelfHu = canPlayerSelfHuNow(state, targetPlayer)

        for (viewer in state.orderedPlayers()) {
            if (!viewer.online) {
                continue
            }
            val pushBuilder = MjDrawPush.newBuilder()
                .setRoomId(state.roomId)
                .setSeat(targetSeat)
                .setTile(if (viewer.seat == targetSeat) drawnTile else -1)
                .setFromTail(fromTail)
                .setWallRemainCount(state.wallRemainCount)
                .setSeatHandCount(targetPlayer.handCards.size)
                .setTurnRemainMs(turnRemainMs)
            if (viewer.seat == targetSeat) {
                pushBuilder
                    .addAllSelfAnGangTiles(selfAnGangTiles)
                    .addAllSelfBuGangTiles(selfBuGangTiles)
                    .setCanSelfHu(canSelfHu)
            }
            mjRoomLifecycleManager.postGamePushToPlayer(viewer, pushBuilder.build())
        }
    }

    /*
     功能：向四家在线玩家按视角私发副露落定推送（隐藏他家暗杠牌面，仅向执行者下发出牌期暗杠/补杠提示）。
     */
    fun pushMeldToAllPlayers(
        state: MjRoomActorState,
        actorPlayer: MjRoomPlayerState,
        meldRecord: MjMeldRecord,
        turnRemainMs: Long,
    ) {
        // 1. 吃/碰后需继续出牌时，预计算副露执行者当前可用的暗杠与补杠提示
        val isChiOrPeng = meldRecord.meldType == MjMeldType.MjMeldChi || meldRecord.meldType == MjMeldType.MjMeldPeng
        val selfAnGangTiles = if (isChiOrPeng) {
            mjRuleManager.findSelfAnGangTiles(actorPlayer.handCards, state.wallRemainCount)
        } else {
            emptyList()
        }
        val selfBuGangTiles = if (isChiOrPeng) {
            mjRuleManager.findSelfBuGangTiles(actorPlayer.handCards, actorPlayer.melds, state.wallRemainCount)
        } else {
            emptyList()
        }
        // 2. 按视角组装防透视副露推送包（向他家隐藏暗杠牌面）并下发给全部在线玩家
        for (viewer in state.orderedPlayers()) {
            if (!viewer.online) {
                continue
            }
            val isSelf = viewer.seat == actorPlayer.seat
            val pushBuilder = MjMeldPush.newBuilder()
                .setRoomId(state.roomId)
                .setSeat(actorPlayer.seat)
                .setMeld(meldRecord.toProto(revealAnGang = isSelf))
                .setSeatHandCount(actorPlayer.handCards.size)
                .setCurrentTurnSeat(actorPlayer.seat)
                .setTurnRemainMs(turnRemainMs)
            if (isSelf) {
                pushBuilder
                    .addAllSelfAnGangTiles(selfAnGangTiles)
                    .addAllSelfBuGangTiles(selfBuGangTiles)
                    .setCanSelfHu(false)
            }
            mjRoomLifecycleManager.postGamePushToPlayer(viewer, pushBuilder.build())
        }
    }

    /*
     功能：处理玩家手动开启或取消托管请求。
     */
    fun handleTrustee(
        state: MjRoomActorState,
        playerId: Long,
        mjTrusteeReq: MjTrusteeReq,
    ): MjTrusteeResp {
        // 1. 校验房间未结束并查找对应玩家
        if (state.finished) {
            return MjTrusteeResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        }
        val player = state.getPlayerById(playerId)
            ?: return MjTrusteeResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()

        // 2. 更新托管状态并返回生效结果
        mjRoomTimerManager.setPlayerTrustee(state, player, enabled = mjTrusteeReq.enabled)
        return MjTrusteeResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setEnabled(player.trustee)
            .build()
    }
}
