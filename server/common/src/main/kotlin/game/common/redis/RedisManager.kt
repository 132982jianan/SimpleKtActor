package game.common.redis

import game.common.config.ConfigLoader
import game.common.config.RedisConfig
import game.common.service.IService
import io.github.oshai.kotlinlogging.KotlinLogging
import io.lettuce.core.RedisClient
import io.lettuce.core.RedisURI
import io.lettuce.core.SetArgs
import io.lettuce.core.api.StatefulRedisConnection
import io.lettuce.core.api.coroutines
import io.lettuce.core.api.coroutines.RedisCoroutinesCommands
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext

private val logger = KotlinLogging.logger {}

/**
 * Redis 7.0 通用异步/协程客户端管理（基于 Lettuce Coroutines，不含具体业务逻辑）：
 * - 负责连接生命周期管理与 Lettuce 协程命令入口
 * - 提供通用 Redis 服务端时间查询与 SET NX EX 锁原语
 */
class RedisManager : IService {
    private var redisClient: RedisClient? = null
    private var statefulRedisConnection: StatefulRedisConnection<String, String>? = null

    lateinit var redisCoroutinesCommands: RedisCoroutinesCommands<String, String>
        private set

    /*
     功能：校验 Redis 键枚举并初始化 Lettuce 连接与协程命令接口。
     */
    fun init() {
        // 1. 校验 Redis 键枚举无冲突并加载配置与环境变量覆盖
        RedisKeyEnum.checkDuplicateKeys()
        val redisConfig = ConfigLoader.load<RedisConfig>("redis").withEnvOverrides()
        // 2. 构造 Lettuce RedisURI 并建立长连接与协程命令句柄
        val redisUriBuilder = RedisURI.builder()
            .withHost(redisConfig.host)
            .withPort(redisConfig.port)
            .withDatabase(redisConfig.database)
            .withTimeout(Duration.ofSeconds(10))
        if (redisConfig.password.isNotBlank()) {
            redisUriBuilder.withPassword(redisConfig.password.toCharArray())
        }
        val redisUri = redisUriBuilder.build()
        val createdRedisClient = RedisClient.create(redisUri)
        redisClient = createdRedisClient
        val createdConnection = createdRedisClient.connect()
        statefulRedisConnection = createdConnection
        redisCoroutinesCommands = createdConnection.coroutines()
        logger.info { "Redis 连接初始化完成: ${redisConfig.host}:${redisConfig.port}, db=${redisConfig.database}" }
    }

    /**
     * 获取当前 Redis 服务端时间戳（毫秒）。
     */
    suspend fun currentRedisTimeMillis(): Long {
        val timeParts = redisCoroutinesCommands.time().toList()
        if (timeParts.size < 2) {
            return System.currentTimeMillis()
        }
        val seconds = timeParts[0].toLong()
        val microseconds = timeParts[1].toLong()
        return seconds * 1000L + microseconds / 1000L
    }

    /**
     * 尝试获取 Redis 分布式锁（SET NX EX，无 Lua 脚本）。
     */
    suspend fun tryLock(
        lockName: String,
        expireSeconds: Long = RedisKeyEnum.LOCK.expireSeconds,
    ): String? {
        // 1. 计算有效过期时间、锁键名与随机令牌
        val safeExpireSeconds = if (expireSeconds > 0L) {
            expireSeconds
        } else {
            RedisKeyEnum.LOCK.expireSeconds
        }
        val lockKey = RedisKeyEnum.LOCK.buildKey(lockName)
        val lockToken = UUID.randomUUID().toString()
        // 2. 通过 SET NX EX 原子抢占锁，成功时返回令牌
        val setResult = redisCoroutinesCommands.set(
            lockKey,
            lockToken,
            SetArgs.Builder.nx().ex(safeExpireSeconds),
        )
        if (setResult == "OK") {
            return lockToken
        }
        return null
    }

    /**
     * 释放 Redis 分布式锁（仅当锁令牌匹配时删除，避免误删他人持有的锁）。
     */
    suspend fun unlock(lockName: String, lockToken: String) {
        // 1. 构造锁键名并检查客户端实例可用性
        val lockKey = RedisKeyEnum.LOCK.buildKey(lockName)
        val activeRedisClient = redisClient ?: return
        // 2. 在独立同步连接上使用 WATCH + MULTI + DEL + EXEC 校验令牌后原子释放锁
        // [BUGFIX] 修复原先非原子 GET + DEL 在锁过期被他人抢占后误删他人锁的竞态 Bug；
        // 遵循规范不使用 Lua 脚本，改为在独立连接上使用 WATCH + MULTI + DEL + EXEC 实现原子 CAS 释放（不污染共享连接）。
        withContext(Dispatchers.IO) {
            activeRedisClient.connect().use { connection ->
                val syncCommands = connection.sync()
                syncCommands.watch(lockKey)
                val currentLockToken = syncCommands.get(lockKey)
                if (currentLockToken == lockToken) {
                    syncCommands.multi()
                    syncCommands.del(lockKey)
                    syncCommands.exec()
                } else {
                    syncCommands.unwatch()
                }
            }
        }
    }

    /*
     功能：关闭当前 Redis 连接并释放 Lettuce 客户端资源。
     */
    fun shutdown() {
        // 先关闭当前 Redis 连接。
        try {
            statefulRedisConnection?.close()
        } catch (exception: Exception) {
            logger.warn(exception) { "关闭 Redis 连接异常" }
        }

        // 再释放 Lettuce 客户端资源。
        try {
            redisClient?.shutdown()
        } catch (exception: Exception) {
            logger.warn(exception) { "关闭 RedisClient 异常" }
        }
    }
}
