package game.center.modules.replay

import game.common.coroutine.Dispatcher
import game.common.modules.ddz.DdzReplayArchiveService
import game.common.modules.gomoku.GomokuReplayArchiveService
import game.common.modules.mj.MjReplayArchiveService
import game.common.modules.moba.MobaReplayArchiveService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/*
 功能：由唯一的 Center 节点定时清理已过期棋谱。
 */
object ReplayCleanupService : IService {
    private val logger = KotlinLogging.logger {}
    private val gomokuReplayArchiveService: GomokuReplayArchiveService
        get() = SingletonFactory.getInst(GomokuReplayArchiveService::class.java)
    private val ddzReplayArchiveService: DdzReplayArchiveService
        get() = SingletonFactory.getInst(DdzReplayArchiveService::class.java)
    private val mjReplayArchiveService: MjReplayArchiveService
        get() = SingletonFactory.getInst(MjReplayArchiveService::class.java)
    private val mobaReplayArchiveService: MobaReplayArchiveService
        get() = SingletonFactory.getInst(MobaReplayArchiveService::class.java)
    private var cleanupJob: Job? = null

    /*
     功能：基础设施就绪后启动清理协程，单次删除失败留待下次重试。
     */
    override suspend fun onAfterInit() {
        cleanupJob = CoroutineScope(Dispatcher.Scheduler).launch {
            while (isActive) {
                try {
                    val nowMillis = GameClock.nowMillis()
                    gomokuReplayArchiveService.deleteExpiredAt(nowMillis)
                    ddzReplayArchiveService.deleteExpiredAt(nowMillis)
                    mjReplayArchiveService.deleteExpiredAt(nowMillis)
                    mobaReplayArchiveService.deleteExpiredAt(nowMillis)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    logger.error(failure) { "清理过期棋谱失败，将在下次巡检重试" }
                }
                delay(60_000L)
            }
        }
    }

    /*
     功能：停服时取消清理任务并等待协程退出。
     */
    override suspend fun onShutdown() {
        cleanupJob?.cancelAndJoin()
    }
}
