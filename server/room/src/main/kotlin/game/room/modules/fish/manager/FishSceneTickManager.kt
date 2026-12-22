package game.room.modules.fish.manager

import game.room.modules.fish.actor.FishSceneActor
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.modules.fish.config.FishConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.FishTimeSyncPush
import game.room.modules.fish.actor.FishSceneActorId
import game.room.modules.fish.actor.FishSceneActorState
import game.rpc.proto.FishSceneTickAsk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 功能：捕鱼场景 20Hz（50ms）防积压节拍调度管理器，驱动双时钟推进、刷鱼/鱼潮、子弹碰撞、超时回收与周期收益回写。
 */
object FishSceneTickManager : IService {
    const val TICK_INTERVAL_MS = 50L
    private const val TIME_SYNC_INTERVAL_MS = 2000L

    private val tickScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val fishSpawnerManager: FishSpawnerManager
        get() = SingletonFactory.getInst(FishSpawnerManager::class.java)

    private val fishCombatManager: FishCombatManager
        get() = SingletonFactory.getInst(FishCombatManager::class.java)

    private val fishSceneLifecycleManager: FishSceneLifecycleManager
        get() = SingletonFactory.getInst(FishSceneLifecycleManager::class.java)

    private val fishSceneBroadcastManager: FishSceneBroadcastManager
        get() = SingletonFactory.getInst(FishSceneBroadcastManager::class.java)

    /*
     功能：安排下一拍防积压 50ms Tick（携带单调递增 tickSeq，房间关闭时自动中止）。
     */
    fun scheduleNextTick(
        fishSceneActor: FishSceneActor,
        delayMs: Long,
    ) {
        // 1. 校验场景运行态并取消上一拍定时器，递增防积压序号
        if (!fishSceneActor.hasState()) {
            return
        }
        val state = fishSceneActor.state
        if (state.closed) {
            return
        }
        state.cancelTickJob()
        val nextTickSeq = ++state.tickSeq
        val roomId = state.roomId
        val clampedDelay = delayMs.coerceIn(1L, TICK_INTERVAL_MS)
        // 2. 启动单次延迟协程，到期后向场景 Actor 投递下一拍 Tick 消息
        state.tickJob = tickScope.launch {
            delay(clampedDelay)
            actorManagerService.postProto(
                FishSceneActorId(roomId),
                FishSceneTickAsk.newBuilder()
                    .setRoomId(roomId)
                    .setTickSeq(nextTickSeq)
                    .build(),
            )
        }
    }

    /*
     功能：在 FishSceneActor 邮箱内执行单拍 50ms 权威模拟并按真实耗时自校准下一拍延迟。
     */
    fun handleTick(
        fishSceneActor: FishSceneActor,
        tickSeq: Long,
    ) {
        // 1. 校验场景状态与 tickSeq，过滤已关闭房间或过期节拍
        if (!fishSceneActor.hasState()) {
            return
        }
        val state = fishSceneActor.state
        if (state.closed || tickSeq != state.tickSeq) {
            return
        }

        // 2. 推进双时钟、鱼群生成/鱼潮状态机与子弹碰撞战斗模拟
        val startNanos = System.nanoTime()
        val tierConfig = FishConfigModule.getTierById(state.tierId)
        if (tierConfig != null) {
            // 同步热重载后的场次名称与炮倍区间
            state.tierName = tierConfig.name
            state.minCannonLevel = tierConfig.minCannonLevel
            state.maxCannonLevel = tierConfig.maxCannonLevel

            stepSingleTick(state)
            fishSpawnerManager.stepSpawnerAndTide(state, tierConfig)
            fishCombatManager.stepBulletsAndCombat(state, tierConfig)
        } else {
            stepSingleTick(state)
        }

        // 3. 巡检断线超时、挂机起立与空房回收；若房间已回收则终止后续调度
        val recycled = fishSceneLifecycleManager.checkTimeoutsAndRecycle(fishSceneActor, state)
        if (recycled || state.closed) {
            return
        }

        // 4. 周期性广播双时钟校准包并批量回写待入账捕鱼收益
        if (state.sceneTimeMs >= state.nextTimeSyncSceneTimeMs) {
            state.nextTimeSyncSceneTimeMs = state.sceneTimeMs + TIME_SYNC_INTERVAL_MS
            fishSceneBroadcastManager.broadcastToRoom(
                state,
                FishTimeSyncPush.newBuilder()
                    .setRoomId(state.roomId)
                    .setSceneTimeMs(state.sceneTimeMs)
                    .setMotionTimeMs(state.motionTimeMs)
                    .setFreezeUntilSceneTimeMs(state.freezeUntilSceneTimeMs)
                    .build(),
            )
        }

        if (state.sceneTimeMs >= state.nextRewardFlushSceneTimeMs) {
            state.nextRewardFlushSceneTimeMs = state.sceneTimeMs + FishConfigModule.rewardSyncIntervalMs.toLong()
            fishCombatManager.flushAllPendingRewards(state)
        }

        // 5. 按本拍实际耗时自校准下一拍延迟并继续防积压调度
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
        val nextDelayMs = (TICK_INTERVAL_MS - elapsedMs).coerceAtLeast(1L)
        scheduleNextTick(fishSceneActor, nextDelayMs)
    }

    /*
     功能：推进单拍双场景时钟（sceneTimeMs 恒定推进 50ms；冰冻期间 motionTimeMs 保持静止零漂移）。
     */
    fun stepSingleTick(state: FishSceneActorState) {
        val wasFrozen = state.isFrozen()
        state.sceneTimeMs += TICK_INTERVAL_MS
        if (!wasFrozen) {
            state.motionTimeMs += TICK_INTERVAL_MS
        }
    }
}
