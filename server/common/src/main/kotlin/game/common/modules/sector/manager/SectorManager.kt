package game.common.modules.sector.manager

import game.common.db.DbSector
import game.common.modules.slg.config.SlgConfigModule
import game.common.mongo.Db
import game.common.redis.RedisManager
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.delay

/*
 功能：多区服初始化与查询管理器，通过 Redis 分布式锁 + MongoDB _id 唯一主键双重防并发，自动补齐至少 3 个默认区服。
 */
object SectorManager : IService {
    private const val SECTOR_INIT_LOCK_NAME = "sector_init"
    private const val SECTOR_INIT_LOCK_EXPIRE_SEC = 10L

    private val defaultSectorNameList = listOf(
        "荣耀一服",
        "苍穹二服",
        "星辰三服",
        "烈焰四服",
        "圣光五服",
    )

    private val redisManager: RedisManager
        get() = SingletonFactory.getInst(RedisManager::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：起服时使用分布式锁串行补齐缺失的默认区服（至少 3 服），若锁暂被其他进程持有则短暂等待后再用主键幂等兜底。
     */
    suspend fun ensureDefaultSectors(): List<DbSector> {
        // 1. 计算目标默认区服数并尝试获取初始化分布式锁
        val targetCount = maxOf(3, SlgConfigModule.defaultSectorCount)
        val lockToken = tryAcquireInitLock()
        try {
            // 2. 查询现有区服并按主键幂等补齐缺失的默认区服文档
            val nowInstant = GameClock.now()
            val existingSectorList = Db.dbSector.findAll()
            val existingIdSet = existingSectorList.map { it._id }.toHashSet()
            var createdCount = 0
            for (sectorId in 1..targetCount) {
                if (sectorId in existingIdSet) {
                    continue
                }
                val sectorName = defaultSectorNameList.getOrElse(sectorId - 1) { "王国${sectorId}服" }
                val newSector = DbSector(
                    _id = sectorId,
                    sectorName = sectorName,
                    crossBlockId = 1,
                    state = 1,
                    firstOpenAt = nowInstant,
                    isNew = true,
                    isRecommend = sectorId == 1,
                    registerLimit = 50000,
                    registeredCount = 0,
                    allowMigrateIn = true,
                )
                // 主键 _id 唯一防重：即便极端锁过期并发也不会覆写已有区服文档
                if (Db.dbSector.insert(newSector)) {
                    createdCount++
                }
            }
            // 3. 重新读取并按区服编号升序返回最终区服列表
            val finalSectors = Db.dbSector.findAll().sortedBy { it._id }
            if (createdCount > 0) {
                logger.info {
                    "多区服初始化完成: 新增补齐=$createdCount, 当前总区服数=${finalSectors.size} (${finalSectors.joinToString { "${it._id}:${it.sectorName}" }})"
                }
            }
            return finalSectors
        } finally {
            // 4. 若持有分布式锁则在退出前安全释放
            if (lockToken != null) {
                try {
                    redisManager.unlock(SECTOR_INIT_LOCK_NAME, lockToken)
                } catch (exception: Exception) {
                    logger.warn(exception) { "释放区服初始化分布式锁异常" }
                }
            }
        }
    }

    /*
     功能：查询全部已开放区服，按 sectorId 升序返回。
     */
    suspend fun listAllSectors(): List<DbSector> {
        val loadedSectors = Db.dbSector.findAll().sortedBy { it._id }
        if (loadedSectors.size < maxOf(3, SlgConfigModule.defaultSectorCount)) {
            return ensureDefaultSectors()
        }
        return loadedSectors
    }

    /*
     功能：按区服 ID 查找单个区服文档。
     */
    suspend fun findSector(sectorId: Int): DbSector? {
        return Db.dbSector.findOne(sectorId)
    }

    /*
     功能：挑选推荐进入区服（优先已开放且未满员的最小注册人数服，兜底返回 1 服）。
     */
    suspend fun pickRecommendedSector(): DbSector {
        val sectors = listAllSectors()
        val candidate = sectors
            .filter { it.state != 3 && it.registeredCount < it.registerLimit }
            .minWithOrNull(compareBy<DbSector> { !it.isRecommend }.thenBy { it.registeredCount }.thenBy { it._id })
        return candidate ?: sectors.first()
    }

    /*
     功能：更新区服注册人数统计（创角 +1，永久迁出 -1，迁入 +1）。
     */
    suspend fun incrementRegisteredCount(sectorId: Int, delta: Int) {
        val existingSector = Db.dbSector.findOne(sectorId) ?: return
        val nextCount = (existingSector.registeredCount + delta).coerceAtLeast(0)
        Db.dbSector.replace(existingSector.copy(registeredCount = nextCount))
    }

    private suspend fun tryAcquireInitLock(): String? {
        // 1. 最多重试 6 次尝试抢占区服初始化分布式锁
        repeat(6) { attempt ->
            val lockToken = try {
                redisManager.tryLock(SECTOR_INIT_LOCK_NAME, SECTOR_INIT_LOCK_EXPIRE_SEC)
            } catch (_: Exception) {
                return null
            }
            if (lockToken != null) {
                return lockToken
            }
            // 2. 未抢到锁时短暂退避等待后再重试
            if (attempt < 5) {
                delay(150L)
            }
        }
        return null
    }
}
