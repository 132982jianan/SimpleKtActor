package game.room.modules.ddz.manager

import game.room.modules.ddz.actor.DdzRoomActor
import game.common.actor.Actor
import game.common.coroutine.Dispatcher
import game.common.modules.ddz.config.DdzConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.DdzPhase
import game.proto.DdzTrusteePush
import game.room.modules.ddz.actor.DdzRoomActorId
import game.room.modules.ddz.actor.DdzRoomActorState
import game.room.modules.ddz.model.DdzRoomPlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 功能：斗地主物理时钟倒计时调度、turnSeq 防过期竞态校验与自动托管代打管理器。
 */
object DdzRoomTimerManager : IService {
    private val timerScope = CoroutineScope(SupervisorJob() + Dispatcher.Scheduler)

    private val ddzRoomActorManager: DdzRoomActorManager
        get() = SingletonFactory.getInst(DdzRoomActorManager::class.java)

    private val ddzRoomPlayManager: DdzRoomPlayManager
        get() = SingletonFactory.getInst(DdzRoomPlayManager::class.java)

    private val ddzRoomLifecycleManager: DdzRoomLifecycleManager
        get() = SingletonFactory.getInst(DdzRoomLifecycleManager::class.java)

    private val ddzAutoPlayManager: DdzAutoPlayManager
        get() = SingletonFactory.getInst(DdzAutoPlayManager::class.java)

    /*
     功能：为当前行动座位开启新的倒计时任务，返回本次行动的剩余毫秒数。
     */
    fun scheduleCurrentTurn(state: DdzRoomActorState): Long {
        // 1. 取消旧计时器并校验房间是否处于进行中阶段
        state.cancelTurnTimer()
        if (state.finished || state.turnState.phase == DdzPhase.DdzPhaseFinished) {
            state.turnState.turnDeadlineNano = 0L
            return 0L
        }

        // 2. 递增防竞态 turnSeq 并按托管状态与对局阶段计算本次超时延迟
        val turnState = state.turnState
        val currentPlayer = state.getPlayerBySeat(turnState.currentTurnSeat) ?: return 0L
        turnState.turnSeq += 1
        val scheduledTurnSeq = turnState.turnSeq

        val delayMillis = if (currentPlayer.trustee) {
            DdzConfigModule.trusteeDelayMs.toLong()
        } else if (turnState.phase == DdzPhase.DdzPhaseBidding) {
            DdzConfigModule.bidTimeoutSec * 1_000L
        } else {
            DdzConfigModule.playTimeoutSec * 1_000L
        }

        // 3. 记录截止单调时钟并启动定时协程投递超时事件
        turnState.turnDeadlineNano = System.nanoTime() + delayMillis * 1_000_000L
        val roomId = state.roomId
        state.turnTimerJob = timerScope.launch {
            delay(delayMillis)
            ddzRoomActorManager.postDdzRoomActorTurnTimeout(roomId, scheduledTurnSeq)
        }
        return delayMillis
    }

    /*
     功能：处理 DdzRoomTurnTimeoutAsk；严格校验 turnSeq 防止与玩家压哨操作竞态。
     */
    suspend fun handleTurnTimeout(
        ddzRoomActor: DdzRoomActor,
        expectedTurnSeq: Int,
    ) {
        // 1. 校验房间状态与 turnSeq 序号，过滤过期超时事件
        if (!ddzRoomActor.hasState()) {
            return
        }
        val state = ddzRoomActor.state
        if (state.finished || state.turnState.phase == DdzPhase.DdzPhaseFinished) {
            return
        }
        if (state.turnState.turnSeq != expectedTurnSeq) {
            return
        }

        // 2. 自动为超时玩家开启托管并立即执行一次智能代打
        val currentPlayer = state.getPlayerBySeat(state.turnState.currentTurnSeat) ?: return
        if (!currentPlayer.trustee) {
            setPlayerTrustee(state, currentPlayer, enabled = true)
        }
        executeAutoAction(ddzRoomActor, currentPlayer)
    }

    /*
     功能：设置指定座位的托管状态并向全桌在线玩家广播 DdzTrusteePush；若轮到该玩家且刚切入托管，立即改用短延迟代打。
     */
    fun setPlayerTrustee(state: DdzRoomActorState, player: DdzRoomPlayerState, enabled: Boolean) {
        // 1. 托管状态无变化则幂等返回，否则更新状态并全桌广播托管通知
        if (player.trustee == enabled) {
            return
        }
        player.trustee = enabled
        val trusteePush = DdzTrusteePush.newBuilder()
            .setRoomId(state.roomId)
            .setSeat(player.seat)
            .setTrustee(enabled)
            .build()
        ddzRoomLifecycleManager.broadcastToOnlinePlayers(state, trusteePush)

        // 2. 若当前正轮到该玩家且刚切入托管，立即重排为托管短延迟计时
        if (enabled && !state.finished && state.turnState.currentTurnSeat == player.seat) {
            scheduleCurrentTurn(state)
        }
    }

    /*
     功能：执行当前行动座位的智能托管代打动作（结合牌力叫分、胜率最优首出/跟牌、队友配合与炸弹时机）。
     */
    private suspend fun executeAutoAction(
        ddzRoomActor: DdzRoomActor,
        currentPlayer: DdzRoomPlayerState,
    ) {
        // 1. 根据当前牌局阶段分流托管决策逻辑
        val state = ddzRoomActor.state
        val turnState = state.turnState
        when (turnState.phase) {
            DdzPhase.DdzPhaseBidding -> {
                // 2. 叫分阶段调用牌力决策并执行托管叫分
                val smartBid = ddzAutoPlayManager.decideBidScore(
                    handCards = currentPlayer.handCards,
                    currentHighestBid = turnState.highestBid,
                    bidTurnsCompleted = turnState.bidTurnsCompleted,
                )
                ddzRoomPlayManager.executeBid(ddzRoomActor, currentPlayer, bidScore = smartBid, autoTrustee = true)
            }
            DdzPhase.DdzPhasePlaying -> {
                // 2. 出牌阶段区分自由首出与跟牌压制，分别调用托管出牌或过牌
                val mustLead = turnState.lastPlaySeat == -1 || turnState.lastPlaySeat == currentPlayer.seat
                if (mustLead) {
                    val chosenLead = ddzAutoPlayManager.chooseLeadPlay(state, currentPlayer)
                    if (chosenLead.isNotEmpty()) {
                        ddzRoomPlayManager.executePlay(ddzRoomActor, currentPlayer, chosenLead, autoTrustee = true)
                    }
                } else {
                    val lastPattern = turnState.lastPattern
                    val chosenFollow = if (lastPattern != null) {
                        ddzAutoPlayManager.chooseFollowPlay(state, currentPlayer, lastPattern, turnState.lastPlaySeat)
                    } else {
                        null
                    }
                    if (chosenFollow != null && chosenFollow.isNotEmpty()) {
                        ddzRoomPlayManager.executePlay(ddzRoomActor, currentPlayer, chosenFollow, autoTrustee = true)
                    } else {
                        ddzRoomPlayManager.executePass(ddzRoomActor, currentPlayer, autoTrustee = true)
                    }
                }
            }
            else -> {
                // 非对局中阶段忽略
            }
        }
    }
}
