package game.game.modules.player.manager

import game.game.modules.player.actor.PlayerActor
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
import game.game.modules.player.model.Player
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

    override fun onGameTimeApplied() {
        clockChangeChannel.trySend(Unit)
    }

    override suspend fun onShutdown() {
        dailyResetJob?.cancelAndJoin()
        dailyResetJob = null
    }

    /** 在 PlayerActor 内调用。登录总是同步，在线检查仅在业务日期变化时执行。 */
    suspend fun synchronize(player: Player, login: Boolean) {
        val now = GameClock.nowMillis()
        val day = Instant.ofEpochMilli(now).atZone(GameConstants.GAME_ZONE).toLocalDate().toKotlinLocalDate()
        val previousSyncDay = player.dbPlayer.lastModuleSyncDay
        val newDay = previousSyncDay == null || day > previousSyncDay
        if (!login && day == previousSyncDay) {
            return
        }

        val onListenerFailure: ((Class<*>, Exception) -> Unit)? = if (login) {
            null
        } else {
            { _, _ -> }
        }
        eventService.sendEventData(PlayerLoginEventData(player, newDay, now, day, login), onListenerFailure)
        eventService.sendEventData(PlayerSyncModuleDataEventData(player, login, day), onListenerFailure)
        eventService.sendEventData(PlayerLoginAfterSyncEventData(player, login), onListenerFailure)
        player.dbPlayer = player.dbPlayer.copy(lastModuleSyncDay = day)
    }
}
