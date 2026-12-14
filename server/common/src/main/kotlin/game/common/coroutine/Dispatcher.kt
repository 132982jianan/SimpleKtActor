package game.common.coroutine

import game.common.actor.Actor
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/*
 功能：全局协程调度器，承载所有 Actor 串行协程与后台定时调度任务。
 */
object Dispatcher {
    // 物理 CPU 核数
    private val cpuCore: Int = Runtime.getRuntime().availableProcessors()

    // [BUGFIX] 修复原 ThreadPoolExecutor 配合无界 LinkedBlockingQueue 时 maximumPoolSize 与 keepAliveTime 永不生效的 Bug：
    // 将 corePoolSize 与 maximumPoolSize 对齐为期望上限，并开启 allowCoreThreadTimeOut(true) 使空闲线程可按 60s 回收。
    private val actorPoolSize: Int = (cpuCore * 2).coerceAtLeast(20)
    private val schedulerPoolSize: Int = 4

    // Actor 业务线程池
    val actorExecutor: ThreadPoolExecutor = ThreadPoolExecutor(
        actorPoolSize,
        actorPoolSize,
        60L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(),
        namedThreadFactory("actor-worker"),
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    // 后台定时任务线程池
    val schedulerExecutor: ThreadPoolExecutor = ThreadPoolExecutor(
        schedulerPoolSize,
        schedulerPoolSize,
        60L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(),
        namedThreadFactory("scheduler-worker"),
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    // Actor 协程调度器
    val Actor: ExecutorCoroutineDispatcher = actorExecutor.asCoroutineDispatcher()

    // 定时任务协程调度器
    val Scheduler: ExecutorCoroutineDispatcher = schedulerExecutor.asCoroutineDispatcher()

    private fun namedThreadFactory(prefix: String): ThreadFactory {
        val index = AtomicInteger(1)
        return ThreadFactory { runnable ->
            val thread = Thread(runnable, "$prefix-${index.getAndIncrement()}")
            thread.isDaemon = true
            thread
        }
    }

    /*
     功能：关闭全局协程调度器线程池。
     */
    fun shutdown() {
        actorExecutor.shutdown()
        schedulerExecutor.shutdown()
    }
}
