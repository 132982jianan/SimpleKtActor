package game.common.modules.gameTime

import game.common.modules.gameTime.manager.GameTimeBroadcastManager
import game.common.modules.gameTime.manager.GameTimeOffsetManager
import game.common.modules.gameTime.model.UpdateGameTimeResponse
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.common.time.IGameTimeListener
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：公共分布式游戏时钟恢复、原子推进与全集群广播同步的唯一业务入口。
 */
object GameTimeService : IService {
    // 模块日志
    private val logger = KotlinLogging.logger {}

    private val gameTimeListeners: List<IGameTimeListener>
        get() = SingletonFactory.getInstances(IGameTimeListener::class.java)


    // 负责 Redis 时间偏移量读写与本机时钟恢复
    private val gameTimeOffsetManager: GameTimeOffsetManager
        get() = SingletonFactory.getInst(GameTimeOffsetManager::class.java)

    // 负责向全集群节点广播同步最新逻辑时钟偏移
    private val gameTimeBroadcastManager: GameTimeBroadcastManager
        get() = SingletonFactory.getInst(GameTimeBroadcastManager::class.java)

    /*
     功能：将新的逻辑时间偏移应用到本机时钟，并通知所有时钟监听器。
     */
    fun applyNodeOffset(offsetMillis: Long, forceReset: Boolean): Boolean {
        if (!GameClock.gmUpdateServerTimeOffset(offsetMillis, forceReset)) {
            return false
        }
        for (listener in gameTimeListeners) {
            listener.onGameTimeApplied()
        }
        return true
    }

    /*
     功能：从 Redis 恢复集群持久化时间偏移到本机时钟。
     */
    suspend fun loadOffset(): Long {
        return gameTimeOffsetManager.loadOffset()
    }

    /*
     功能：推进集群逻辑时钟到目标毫秒时间戳并广播全服同步。
     */
    suspend fun advanceToTargetMillis(targetMillis: Long): UpdateGameTimeResponse {
        // 1. 校验目标时间不得早于当前逻辑时间或物理系统时间
        val sysNow = GameClock.systemNowMillis()
        val curGameNow = GameClock.nowMillis()
        if (targetMillis < curGameNow || targetMillis < sysNow) {
            return UpdateGameTimeResponse(
                success = false,
                message = "目标时间不能早于当前逻辑时间或物理系统时间（如需回退请使用重置功能）",
                systemTimeMillis = sysNow,
                gameTimeMillis = curGameNow,
                offsetMillis = GameClock.gmTimeOffsetMillis(),
                dayKey = GameClock.currentDayKey(),
                nodes = emptyList(),
            )
        }

        // 2. 计算目标偏移量并在 Redis 中原子推进持久化偏移
        val targetOffset = targetMillis - sysNow
        val (applied, finalOffset) = gameTimeOffsetManager.advanceOffset(targetOffset)
        if (!applied) {
            return UpdateGameTimeResponse(
                success = false,
                message = "目标偏移量小于集群当前已生效偏移量（$finalOffset ms）",
                systemTimeMillis = GameClock.systemNowMillis(),
                gameTimeMillis = GameClock.nowMillis(),
                offsetMillis = finalOffset,
                dayKey = GameClock.currentDayKey(),
                nodes = emptyList(),
            )
        }

        // 3. 向全集群节点广播同步新偏移量并汇总结果返回
        val nodeResults = gameTimeBroadcastManager.callAllDaemonUpdateGameTime(finalOffset, forceReset = false)
        val allSuccess = nodeResults.all { it.reachable && it.applied }
        logger.info {
            "分布式时间推进完成: offsetMillis=$finalOffset, dayKey=${GameClock.currentDayKey()}, syncedNodes=${nodeResults.size}"
        }
        return UpdateGameTimeResponse(
            success = allSuccess,
            message = if (allSuccess) "集群时间已同步推进" else "部分节点同步异常，请查看节点明细",
            systemTimeMillis = GameClock.systemNowMillis(),
            gameTimeMillis = GameClock.nowMillis(),
            offsetMillis = finalOffset,
            dayKey = GameClock.currentDayKey(),
            nodes = nodeResults,
        )
    }

    /*
     功能：重置全集群逻辑时钟为物理系统时间。
     */
    suspend fun resetToSystemTime(): UpdateGameTimeResponse {
        // 1. 清零 Redis 持久化偏移并清理旧逻辑时间下的过期档案
        gameTimeOffsetManager.resetToZero()
        // 2. 向全集群节点广播强制重置逻辑时钟为物理时间
        val nodeResults = gameTimeBroadcastManager.callAllDaemonUpdateGameTime(0L, forceReset = true)
        val allSuccess = nodeResults.all { it.reachable && it.applied }
        logger.info { "分布式时间已重置为物理系统时间: syncedNodes=${nodeResults.size}" }
        // 3. 汇总各节点重置状态返回响应
        return UpdateGameTimeResponse(
            success = allSuccess,
            message = if (allSuccess) "集群时间已重置为系统时间" else "部分节点重置异常，请查看节点明细",
            systemTimeMillis = GameClock.systemNowMillis(),
            gameTimeMillis = GameClock.nowMillis(),
            offsetMillis = 0L,
            dayKey = GameClock.currentDayKey(),
            nodes = nodeResults,
        )
    }
}
