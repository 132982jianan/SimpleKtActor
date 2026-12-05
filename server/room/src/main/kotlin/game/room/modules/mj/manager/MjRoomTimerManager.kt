package game.room.modules.mj.manager

import game.common.actor.Actor
import game.common.coroutine.Dispatcher
import game.common.modules.mj.config.MjConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.MjPhase
import game.proto.MjTrusteePush
import game.room.modules.mj.model.MjClaimWindowState
import game.room.modules.mj.model.MjRoomActorId
import game.room.modules.mj.model.MjRoomActorState
import game.room.modules.mj.model.MjRoomPlayerState
import game.room.modules.mj.model.MjSubmittedClaim
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 功能：经典大众麻将物理倒计时调度、turnSeq 防压哨竞态校验、分级超时处理（响应窗超时不强制托管）与托管自动代打管理器。
 */
object MjRoomTimerManager : IService {
    private val timerScope = CoroutineScope(SupervisorJob() + Dispatcher.Scheduler)

    private val mjRoomActorManager: MjRoomActorManager
        get() = SingletonFactory.getInst(MjRoomActorManager::class.java)

    private val mjRoomLifecycleManager: MjRoomLifecycleManager
        get() = SingletonFactory.getInst(MjRoomLifecycleManager::class.java)

    private val mjRoomPlayManager: MjRoomPlayManager
        get() = SingletonFactory.getInst(MjRoomPlayManager::class.java)

    private val mjRoomClaimManager: MjRoomClaimManager
        get() = SingletonFactory.getInst(MjRoomClaimManager::class.java)

    /*
     功能：为当前出牌座位开启物理倒计时任务（托管态使用短延迟），返回本次倒计时毫秒数。
     */
    fun scheduleDiscardTurn(state: MjRoomActorState): Long {
        state.cancelTurnTimer()
        if (state.finished || state.phase != MjPhase.MjPhaseWaitDiscard) {
            state.turnDeadlineNano = 0L
            return 0L
        }
        val currentPlayer = state.getPlayerBySeat(state.currentTurnSeat) ?: return 0L
        state.turnSeq += 1
        val scheduledTurnSeq = state.turnSeq

        val delayMillis = if (currentPlayer.trustee) {
            MjConfigModule.trusteeDelayMs.toLong()
        } else {
            MjConfigModule.discardTimeoutSec * 1_000L
        }
        state.turnDeadlineNano = System.nanoTime() + delayMillis * 1_000_000L
        val roomId = state.roomId
        state.turnTimerJob = timerScope.launch {
            delay(delayMillis)
            mjRoomActorManager.postMjRoomActorTurnTimeout(roomId, scheduledTurnSeq)
        }
        return delayMillis
    }

    /*
     功能：开启响应窗口总物理倒计时，并在存在托管待决玩家时自动调度短延迟托管表态。
     */
    fun startClaimWindowTimer(state: MjRoomActorState, window: MjClaimWindowState): Long {
        val totalMs = MjConfigModule.claimTimeoutSec * 1_000L
        window.windowDeadlineNano = System.nanoTime() + totalMs * 1_000_000L
        rescheduleClaimWindowTimer(state, window)
        return totalMs
    }

    /*
     功能：按当前响应窗口剩余时间与待决托管玩家情况重新调度单一定时任务。
     */
    fun rescheduleClaimWindowTimer(state: MjRoomActorState, window: MjClaimWindowState) {
        state.cancelTurnTimer()
        if (state.finished || state.claimWindow !== window) {
            return
        }
        val pendingSeats = window.pendingSeats()
        if (pendingSeats.isEmpty()) {
            return
        }
        val hasPendingTrustee = pendingSeats.any { seat ->
            state.getPlayerBySeat(seat)?.trustee == true
        }
        val remainMs = window.remainingWindowMillis()
        val delayMillis = if (hasPendingTrustee) {
            minOf(MjConfigModule.trusteeDelayMs.toLong(), remainMs).coerceAtLeast(50L)
        } else {
            remainMs.coerceAtLeast(50L)
        }

        state.turnSeq += 1
        val scheduledTurnSeq = state.turnSeq
        val roomId = state.roomId
        state.turnTimerJob = timerScope.launch {
            delay(delayMillis)
            mjRoomActorManager.postMjRoomActorTurnTimeout(roomId, scheduledTurnSeq)
        }
    }

    /*
     功能：处理 MjRoomTurnTimeoutAsk；核对 turnSeq 防止压哨竞态，区分出牌超时切托管与响应窗口超时仅自动过牌。
     */
    fun handleTurnTimeout(
        actor: Actor<MjRoomActorId, MjRoomActorState>,
        expectedTurnSeq: Int,
    ) {
        if (!actor.hasState()) {
            return
        }
        val state = actor.state
        if (state.finished || state.phase == MjPhase.MjPhaseFinished) {
            return
        }
        if (state.turnSeq != expectedTurnSeq) {
            return
        }

        when (state.phase) {
            MjPhase.MjPhaseWaitDiscard -> {
                val currentPlayer = state.getPlayerBySeat(state.currentTurnSeat) ?: return
                if (!currentPlayer.trustee) {
                    setPlayerTrustee(state, currentPlayer, enabled = true, triggerReschedule = false)
                }
                executeTrusteeDiscardTurn(actor, currentPlayer)
            }
            MjPhase.MjPhaseClaimWindow,
            MjPhase.MjPhaseQiangGangWindow,
            -> {
                val window = state.claimWindow ?: return
                handleClaimWindowTimeout(actor, window)
            }
            else -> {
                // 其他阶段忽略
            }
        }
    }

    /*
     功能：切换指定座位的托管状态并广播 MjTrusteePush；切入托管且当前有待办操作时自动改用短延迟代打。
     */
    fun setPlayerTrustee(
        state: MjRoomActorState,
        player: MjRoomPlayerState,
        enabled: Boolean,
        triggerReschedule: Boolean = true,
    ) {
        if (player.trustee == enabled) {
            return
        }
        player.trustee = enabled
        val trusteePush = MjTrusteePush.newBuilder()
            .setRoomId(state.roomId)
            .setSeat(player.seat)
            .setTrustee(enabled)
            .build()
        mjRoomLifecycleManager.broadcastToOnlinePlayers(state, trusteePush)

        if (!triggerReschedule || state.finished) {
            return
        }
        if (enabled && state.phase == MjPhase.MjPhaseWaitDiscard && state.currentTurnSeat == player.seat) {
            scheduleDiscardTurn(state)
        } else if (enabled) {
            val activeWindow = state.claimWindow
            if (activeWindow != null &&
                player.seat in activeWindow.seat2OptionMap &&
                player.seat !in activeWindow.seat2SubmittedMap
            ) {
                rescheduleClaimWindowTimer(state, activeWindow)
            }
        }
    }

    private fun executeTrusteeDiscardTurn(
        actor: Actor<MjRoomActorId, MjRoomActorState>,
        currentPlayer: MjRoomPlayerState,
    ) {
        val state = actor.state
        // 托管出牌期：若可自摸胡牌则自动自摸，否则摸什么打什么（无刚摸牌时打最后一张）
        if (mjRoomPlayManager.canPlayerSelfHuNow(state, currentPlayer)) {
            mjRoomPlayManager.executeSelfHu(actor, currentPlayer, autoTrustee = true)
            return
        }
        val tileToDiscard = if (currentPlayer.drawnTile >= 0 && currentPlayer.countTile(currentPlayer.drawnTile) > 0) {
            currentPlayer.drawnTile
        } else {
            currentPlayer.handCards.lastOrNull() ?: return
        }
        mjRoomPlayManager.executeDiscard(actor, currentPlayer, tile = tileToDiscard, autoTrustee = true)
    }

    private fun handleClaimWindowTimeout(
        actor: Actor<MjRoomActorId, MjRoomActorState>,
        window: MjClaimWindowState,
    ) {
        val state = actor.state
        // 1. 先处理所有处于托管态的待决玩家（可胡自动胡，其余自动过）
        val pendingTrusteeSeats = window.pendingSeats().filter { seat ->
            state.getPlayerBySeat(seat)?.trustee == true
        }
        for (seat in pendingTrusteeSeats) {
            if (state.finished || state.claimWindow !== window) {
                return
            }
            val option = window.seat2OptionMap[seat] ?: continue
            val actionType = if (option.canHu) {
                MjSubmittedClaim.ACTION_HU
            } else {
                MjSubmittedClaim.ACTION_PASS
            }
            mjRoomClaimManager.submitClaimAndEvaluate(
                actor = actor,
                claim = MjSubmittedClaim(
                    seat = seat,
                    actionType = actionType,
                    autoTrustee = true,
                ),
            )
        }

        if (state.finished || state.claimWindow !== window) {
            return
        }

        // 2. 若响应窗口整体倒计时到期，所有剩余未托管玩家自动提交 Pass（保持 trustee=false 不强制切托管）
        if (window.remainingWindowMillis() <= 50L) {
            val remainingSeats = window.pendingSeats().toList()
            for (seat in remainingSeats) {
                if (state.finished || state.claimWindow !== window) {
                    return
                }
                mjRoomClaimManager.submitClaimAndEvaluate(
                    actor = actor,
                    claim = MjSubmittedClaim(
                        seat = seat,
                        actionType = MjSubmittedClaim.ACTION_PASS,
                        autoTrustee = false,
                    ),
                )
            }
        } else {
            // 仅托管提前表态，人工玩家仍有剩余倒计时，重新调度余下时间
            rescheduleClaimWindowTimer(state, window)
        }
    }
}
