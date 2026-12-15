package game.common.modules.sector

import game.common.db.DbSector
import game.common.modules.sector.manager.SectorManager
import game.common.service.IService
import game.common.service.SingletonFactory

/*
 功能：多区服元数据领域唯一对外入口，负责起服幂等补齐默认区服（至少 3 服支撑跨服）及区服查询与人数统计。
 */
object SectorService : IService {
    private val sectorManager: SectorManager
        get() = SingletonFactory.getInst(SectorManager::class.java)

    /*
     功能：起服时在分布式锁保护下幂等补齐缺失的默认区服（1服/2服/3服），支持多进程并发安全启动。
     */
    suspend fun ensureDefaultSectors(): List<DbSector> {
        return sectorManager.ensureDefaultSectors()
    }

    /*
     功能：按区服编号升序返回全部已配置区服列表。
     */
    suspend fun listAllSectors(): List<DbSector> {
        return sectorManager.listAllSectors()
    }

    /*
     功能：查询指定区服文档。
     */
    suspend fun findSector(sectorId: Int): DbSector? {
        return sectorManager.findSector(sectorId)
    }

    /*
     功能：推荐一个当前人数最少且允许注册的默认区服（用于新账号自动推荐）。
     */
    suspend fun pickRecommendedSector(): DbSector {
        return sectorManager.pickRecommendedSector()
    }

    /*
     功能：递增指定区服已创角人数。
     */
    suspend fun incrementRegisteredCount(sectorId: Int, delta: Int) {
        sectorManager.incrementRegisteredCount(sectorId, delta)
    }
}
