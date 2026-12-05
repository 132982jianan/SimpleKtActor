package game.common.coroutine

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

    // Actor 业务线程池
    val actorExecutor: ThreadPoolExecutor = ThreadPoolExecutor(
        cpuCore.coerceAtLeast(10),
        (cpuCore * 2).coerceAtLeast(20),
        60L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(),
        namedThreadFactory("actor-worker"),
    )

    // 后台定时任务线程池
    val schedulerExecutor: ThreadPoolExecutor = ThreadPoolExecutor(
        2,
        4,
        60L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(),
        namedThreadFactory("scheduler-worker"),
    )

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
