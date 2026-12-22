package game.room.modules.mj.manager

import game.room.modules.mj.actor.MjRoomActor
import game.common.actor.Actor
import game.common.coroutine.Dispatcher
import game.common.modules.mj.config.MjConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.MjPhase
import game.proto.MjTrusteePush
import game.room.modules.mj.model.MjClaimWindowState
import game.room.modules.mj.actor.MjRoomActorId
import game.room.modules.mj.actor.MjRoomActorState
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
        // 1. 取消旧计时器并校验房间处于等待出牌阶段
        state.cancelTurnTimer()
        if (state.finished || state.phase != MjPhase.MjPhaseWaitDiscard) {
            state.turnDeadlineNano = 0L
            return 0L
        }
        // 2. 递增 turnSeq、按托管态计算超时毫秒数并启动定时任务投递超时事件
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
        // 1. 取消旧计时器并校验响应窗口仍有效且存在未表态座位
        state.cancelTurnTimer()
        if (state.finished || state.claimWindow !== window) {
            return
        }
        val pendingSeats = window.pendingSeats()
        if (pendingSeats.isEmpty()) {
            return
        }
        // 2. 若存在待决托管玩家则取托管短延迟，否则按窗口剩余时间排期
        val hasPendingTrustee = pendingSeats.any { seat ->
            state.getPlayerBySeat(seat)?.trustee == true
        }
        val remainMs = window.remainingWindowMillis()
        val delayMillis = if (hasPendingTrustee) {
            minOf(MjConfigModule.trusteeDelayMs.toLong(), remainMs).coerceAtLeast(50L)
        } else {
            remainMs.coerceAtLeast(50L)
        }

        // 3. 递增防竞态 turnSeq 并启动定时协程触发窗口超时检查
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
        mjRoomActor: MjRoomActor,
        expectedTurnSeq: Int,
    ) {
        // 1. 校验房间状态与 turnSeq 序号，过滤已结束房间或过期超时事件
        if (!mjRoomActor.hasState()) {
            return
        }
        val state = mjRoomActor.state
        if (state.finished || state.phase == MjPhase.MjPhaseFinished) {
            return
        }
        if (state.turnSeq != expectedTurnSeq) {
            return
        }

        // 2. 按阶段分流处理：出牌超时自动切托管并代打，响应窗口超时执行窗口表态收口
        when (state.phase) {
            MjPhase.MjPhaseWaitDiscard -> {
                val currentPlayer = state.getPlayerBySeat(state.currentTurnSeat) ?: return
                if (!currentPlayer.trustee) {
                    setPlayerTrustee(state, currentPlayer, enabled = true, triggerReschedule = false)
                }
                executeTrusteeDiscardTurn(mjRoomActor, currentPlayer)
            }
            MjPhase.MjPhaseClaimWindow,
            MjPhase.MjPhaseQiangGangWindow,
            -> {
                val window = state.claimWindow ?: return
                handleClaimWindowTimeout(mjRoomActor, window)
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
        // 1. 托管状态无变化则幂等返回，否则更新标记并向全桌广播托管变更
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

        // 2. 切入托管且当前有本人待办操作（出牌期或待决响应窗口）时重排为短延迟计时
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
        mjRoomActor: MjRoomActor,
        currentPlayer: MjRoomPlayerState,
    ) {
        // 1. 托管出牌期优先检查是否可自摸，能胡直接自动自摸
        val state = mjRoomActor.state
        // 托管出牌期：若可自摸胡牌则自动自摸，否则摸什么打什么（无刚摸牌时打最后一张）
        if (mjRoomPlayManager.canPlayerSelfHuNow(state, currentPlayer)) {
            mjRoomPlayManager.executeSelfHu(mjRoomActor, currentPlayer, autoTrustee = true)
            return
        }
        // 2. 否则执行摸打策略（优先打出刚摸牌，无则打末尾手牌）
        val tileToDiscard = if (currentPlayer.drawnTile >= 0 && currentPlayer.countTile(currentPlayer.drawnTile) > 0) {
            currentPlayer.drawnTile
        } else {
            currentPlayer.handCards.lastOrNull() ?: return
        }
        mjRoomPlayManager.executeDiscard(mjRoomActor, currentPlayer, tile = tileToDiscard, autoTrustee = true)
    }

    private fun handleClaimWindowTimeout(
        mjRoomActor: MjRoomActor,
        window: MjClaimWindowState,
    ) {
        val state = mjRoomActor.state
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
                mjRoomActor = mjRoomActor,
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
                    mjRoomActor = mjRoomActor,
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
