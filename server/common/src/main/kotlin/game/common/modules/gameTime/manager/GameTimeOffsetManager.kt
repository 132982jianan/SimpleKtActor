package game.common.modules.gameTime.manager

import game.common.modules.ddz.DdzReplayArchiveService
import game.common.modules.gomoku.GomokuReplayArchiveService
import game.common.modules.mail.MailArchiveService
import game.common.modules.mj.MjReplayArchiveService
import game.common.modules.moba.MobaReplayArchiveService
import game.common.redis.RedisKeyEnum
import game.common.redis.RedisManager
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/*
 功能：分布式时间偏移持久化管理器，通过进程内互斥锁与 Redis SET NX EX 锁保护偏移量读写。
 */
object GameTimeOffsetManager : IService {
    private const val LOCK_RETRY_COUNT = 20
    private const val LOCK_RETRY_INTERVAL_MILLIS = 50L

    private val gomokuReplayArchiveService: GomokuReplayArchiveService
        get() = SingletonFactory.getInst(GomokuReplayArchiveService::class.java)

    private val ddzReplayArchiveService: DdzReplayArchiveService
        get() = SingletonFactory.getInst(DdzReplayArchiveService::class.java)

    private val mjReplayArchiveService: MjReplayArchiveService
        get() = SingletonFactory.getInst(MjReplayArchiveService::class.java)

    private val mobaReplayArchiveService: MobaReplayArchiveService
        get() = SingletonFactory.getInst(MobaReplayArchiveService::class.java)

    private val mailArchiveService: MailArchiveService
        get() = SingletonFactory.getInst(MailArchiveService::class.java)

    private val redisManager: RedisManager
        get() = SingletonFactory.getInst(RedisManager::class.java)

    private val timeOffsetMutex = Mutex()

    // 模块日志
    private val logger = KotlinLogging.logger {}

    /*
     功能：读取 Redis 持久化时间偏移并恢复本机逻辑时钟。
     */
    suspend fun loadOffset(): Long {
        val persistedOffsetMillis = readPersistedOffsetMillis()
        GameClock.gmUpdateServerTimeOffset(persistedOffsetMillis, forceReset = true)
        logger.info {
            "分布式时钟加载完成: offsetMillis=$persistedOffsetMillis, gameTimeMillis=${GameClock.nowMillis()}, dayKey=${GameClock.currentDayKey()}"
        }
        return persistedOffsetMillis
    }

    /*
     功能：加锁推进 Redis 中的集群时间偏移并同步更新本机时钟。
     */
    suspend fun advanceOffset(offsetMillis: Long): Pair<Boolean, Long> {
        val targetOffsetMillis = offsetMillis.coerceAtLeast(0L)
        return withTimeOffsetLock {
            val currentOffsetMillis = readPersistedOffsetMillis()
            if (targetOffsetMillis < currentOffsetMillis) {
                return@withTimeOffsetLock false to currentOffsetMillis
            }
            writePersistedOffsetMillis(targetOffsetMillis)
            GameClock.gmUpdateServerTimeOffset(targetOffsetMillis, forceReset = false)
            true to targetOffsetMillis
        }
    }

    /*
     功能：将集群时间偏移清零并重置本机时钟为物理时间。
     */
    suspend fun resetToZero(): Long {
        return withTimeOffsetLock {
            // 1. 回拨前按旧逻辑时间清理各玩法棋谱与过期邮件，防止时间回退导致过期记录复活
            val previousOffsetMillis = readPersistedOffsetMillis()
            val previousLogicalNowMillis = GameClock.systemNowMillis() + previousOffsetMillis
            gomokuReplayArchiveService.deleteExpiredAt(previousLogicalNowMillis)
            ddzReplayArchiveService.deleteExpiredAt(previousLogicalNowMillis)
            mjReplayArchiveService.deleteExpiredAt(previousLogicalNowMillis)
            mobaReplayArchiveService.deleteExpiredAt(previousLogicalNowMillis)
            mailArchiveService.deleteExpiredAt(previousLogicalNowMillis)
            // 2. 将持久化时间偏移归零并强制重置本机时钟为物理时间
            writePersistedOffsetMillis(0L)
            GameClock.gmUpdateServerTimeOffset(0L, forceReset = true)
            0L
        }
    }

    private suspend fun readPersistedOffsetMillis(): Long {
        val rawOffsetText = redisManager.redisCoroutinesCommands.get(RedisKeyEnum.GAME_TIME_OFFSET.key) ?: return 0L
        return rawOffsetText.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    }

    private suspend fun writePersistedOffsetMillis(offsetMillis: Long) {
        val safeOffsetMillis = offsetMillis.coerceAtLeast(0L)
        redisManager.redisCoroutinesCommands.set(RedisKeyEnum.GAME_TIME_OFFSET.key, safeOffsetMillis.toString())
    }

    private suspend fun <T> withTimeOffsetLock(block: suspend () -> T): T {
        return timeOffsetMutex.withLock {
            val lockName = RedisKeyEnum.GAME_TIME_OFFSET.key
            var lockToken: String? = null
            for (attempt in 1..LOCK_RETRY_COUNT) {
                lockToken = redisManager.tryLock(lockName)
                if (lockToken != null) {
                    break
                }
                if (attempt < LOCK_RETRY_COUNT) {
                    delay(LOCK_RETRY_INTERVAL_MILLIS)
                }
            }
            val acquiredLockToken = lockToken
                ?: throw IllegalStateException("获取分布式时间修改锁超时: lockName=$lockName")
            try {
                block()
            } finally {
                // [BUGFIX] 在 NonCancellable 上下文中释放 Redis 锁，避免协程被取消时 unlock 直接抛 CancellationException 导致锁残留至 TTL 过期。
                withContext(NonCancellable) {
                    redisManager.unlock(lockName, acquiredLockToken)
                }
            }
        }
    }
}
