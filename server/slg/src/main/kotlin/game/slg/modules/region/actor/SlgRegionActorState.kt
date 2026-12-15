package game.slg.modules.region.actor

import game.common.actor.ActorStateBase
import game.common.db.DbSlgMapObj
import game.common.db.DbSlgTroop
import game.slg.modules.region.model.SlgAoiBucketGrid
import kotlinx.coroutines.Job

/*
 功能：单个 100×100 SlgRegionActor 的完整内存状态，包含占格矩阵、静态实体、活跃部队、20×20 AOI 桶与 30s 脏标刷盘缓冲。
 */
data class SlgRegionActorState(
    val mapId: Int,
    val regionX: Int,
    val regionY: Int,
    val aoiGrid: SlgAoiBucketGrid = SlgAoiBucketGrid(regionX, regionY),
    // 100x100 占格矩阵：局部格子索引 -> 占用该格的 objId（0 表示空闲）
    val occupancyGrid: LongArray = LongArray(aoiGrid.regionSize * aoiGrid.regionSize),
    // 本区块静态实体表
    val objId2EntityMap: MutableMap<Long, DbSlgMapObj> = linkedMapOf(),
    // 本区块活跃部队表
    val troopId2EntityMap: MutableMap<Long, DbSlgTroop> = linkedMapOf(),
    // 跨区交接幂等防重表：troopId -> 已接收最大 handoverSeq
    val troopId2LastHandoverSeqMap: MutableMap<Long, Int> = linkedMapOf(),
    // 30s 脏标落盘集合
    val dirtyObjIdSet: MutableSet<Long> = linkedSetOf(),
    val deletedObjIdSet: MutableSet<Long> = linkedSetOf(),
    val dirtyTroopIdSet: MutableSet<Long> = linkedSetOf(),
    val deletedTroopIdSet: MutableSet<Long> = linkedSetOf(),
    var tickSeq: Long = 0L,
    var tickCounter: Int = 0,
    var tickJob: Job? = null,
    var stopped: Boolean = false,
) : ActorStateBase<SlgRegionActorId>
