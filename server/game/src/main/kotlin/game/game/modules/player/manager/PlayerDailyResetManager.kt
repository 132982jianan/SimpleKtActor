package game.game.modules.player.manager

import game.common.actor.ActorManagerService
import game.common.constant.GameConstants
import game.common.coroutine.Dispatcher
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.modules.event.EventService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.common.time.IGameTimeListener
import game.game.modules.event.model.PlayerLoginAfterSyncEventData
import game.game.modules.event.model.PlayerLoginEventData
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.player.actor.PlayerActorId
import game.game.modules.player.actor.PlayerActorState
import game.rpc.proto.PlayerCheckDayAsk
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.toKotlinLocalDate

/** 每个 Game 只调度一个上海零点定时器。定时器和 GM 通知均不直接访问玩家。 */
object PlayerDailyResetManager : IGameTimeListener {
    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val clockChangeChannel = Channel<Unit>(Channel.CONFLATED)
    private var dailyResetJob: Job? = null

    override suspend fun onAfterInit() {
        dailyResetJob = CoroutineScope(Dispatcher.Scheduler).launch(
            context = CallOriginContext(CallOrigin.formatComponent("PlayerDailyResetManager")),
            start = CoroutineStart.UNDISPATCHED,
        ) {
            var lastDay = GameClock.today()
            while (isActive) {
                val now = GameClock.nowZoned()
                val day = now.toLocalDate()
                if (day.toKotlinLocalDate() != lastDay) {
                    lastDay = day.toKotlinLocalDate()
                    actorManagerService.broadcastProto(PlayerActorId::class, PlayerCheckDayAsk.getDefaultInstance())
                }
                val midnight = day.plusDays(1).atStartOfDay(GameConstants.GAME_ZONE)
                val waitMillis = midnight.toInstant().toEpochMilli() - now.toInstant().toEpochMilli()
                withTimeoutOrNull(waitMillis) { clockChangeChannel.receive() }
            }
        }
    }

    /*
     功能：响应逻辑时间变更通知，唤醒跨天调度协程重新计算零点等待时间。
     */
    override fun onGameTimeApplied() {
        clockChangeChannel.trySend(Unit)
    }

    override suspend fun onShutdown() {
        dailyResetJob?.cancelAndJoin()
        dailyResetJob = null
    }

    /** 在 PlayerActor 内调用。登录总是同步，在线检查仅在业务日期变化时执行。 */
    suspend fun synchronize(playerActorState: PlayerActorState, login: Boolean) {
        // 1. 计算当前上海业务日并判定是否发生跨日或需要登录同步
        val now = GameClock.nowMillis()
        val day = Instant.ofEpochMilli(now).atZone(GameConstants.GAME_ZONE).toLocalDate().toKotlinLocalDate()
        val previousSyncDay = playerActorState.dbPlayer.lastModuleSyncDay
        val newDay = previousSyncDay == null || day > previousSyncDay
        if (!login && day == previousSyncDay) {
            return
        }

        // 2. 依次派发登录、模块数据同步与同步后收尾事件（在线跨天忽略单监听器异常）
        val onListenerFailure: ((Class<*>, Exception) -> Unit)? = if (login) {
            null
        } else {
            { _, _ -> }
        }
        eventService.sendEventData(PlayerLoginEventData(playerActorState, newDay, now, day, login), onListenerFailure)
        eventService.sendEventData(PlayerSyncModuleDataEventData(playerActorState, login, day), onListenerFailure)
        eventService.sendEventData(PlayerLoginAfterSyncEventData(playerActorState, login), onListenerFailure)
        // 3. 记录本次模块同步完成的业务日期
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(lastModuleSyncDay = day)
    }
}
