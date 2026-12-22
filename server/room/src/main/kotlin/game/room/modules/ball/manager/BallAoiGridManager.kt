package game.room.modules.ball.manager

import game.common.service.IService
import game.room.modules.ball.actor.BallRoomActorState
import game.room.modules.ball.model.BallCellEntity
import game.room.modules.ball.model.BallPlayerEntity
import game.room.modules.ball.model.BallStaticEntity
import kotlin.math.sqrt

/*
 功能：球球大作战动态空间网格 AOI 管理器，负责实体入桶迁移、多球视野并集去重与动态视口缩放。
 */
object BallAoiGridManager : IService {
    private const val VIEW_MARGIN = 100f
    private const val MAX_HALF_WIDTH = 1300f

    /*
     功能：将新建分身球插入房间状态与空间网格。
     */
    fun addCell(state: BallRoomActorState, cell: BallCellEntity) {
        cell.bucketIndex = state.aoiGrid.insert(cell.entityId, cell.x, cell.y)
        state.entityId2CellMap[cell.entityId] = cell
        state.playerId2EntityMap[cell.ownerId]?.cellIdSet?.add(cell.entityId)
    }

    /*
     功能：将分身球从空间网格与房间状态移除。
     */
    fun removeCell(state: BallRoomActorState, cell: BallCellEntity) {
        state.aoiGrid.remove(cell.entityId, cell.bucketIndex)
        state.entityId2CellMap.remove(cell.entityId)
        state.playerId2EntityMap[cell.ownerId]?.cellIdSet?.remove(cell.entityId)
    }

    /*
     功能：更新分身球坐标并仅在跨网格桶时迁移索引。
     */
    fun updateCellPosition(state: BallRoomActorState, cell: BallCellEntity) {
        cell.bucketIndex = state.aoiGrid.move(cell.entityId, cell.bucketIndex, cell.x, cell.y)
    }

    /*
     功能：将静态或低频实体（食物/孢子/绿刺）插入房间状态与空间网格。
     */
    fun addStatic(state: BallRoomActorState, entity: BallStaticEntity) {
        entity.bucketIndex = state.aoiGrid.insert(entity.entityId, entity.x, entity.y)
        state.entityId2StaticMap[entity.entityId] = entity
    }

    /*
     功能：将静态或低频实体从空间网格与房间状态移除。
     */
    fun removeStatic(state: BallRoomActorState, entity: BallStaticEntity) {
        state.aoiGrid.remove(entity.entityId, entity.bucketIndex)
        state.entityId2StaticMap.remove(entity.entityId)
    }

    /*
     功能：更新飞行中孢子或刺球坐标并按需迁移桶索引。
     */
    fun updateStaticPosition(state: BallRoomActorState, entity: BallStaticEntity) {
        entity.bucketIndex = state.aoiGrid.move(entity.entityId, entity.bucketIndex, entity.x, entity.y)
    }

    /*
     功能：计算单个玩家所有分身球外接包围盒并集 + 随总质量动态缩放的视口查询矩形，返回当前可见实体 ID 集合。
     */
    fun queryPlayerVisibleEntities(
        state: BallRoomActorState,
        playerEntity: BallPlayerEntity,
    ): HashSet<Long> {
        // 1. 统计玩家所有存活分身球的外接包围盒与总质量
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var totalMass = 0f
        var aliveCount = 0

        for (cellId in playerEntity.cellIdSet) {
            val cell = state.entityId2CellMap[cellId] ?: continue
            if (cell.x < minX) minX = cell.x
            if (cell.x > maxX) maxX = cell.x
            if (cell.y < minY) minY = cell.y
            if (cell.y > maxY) maxY = cell.y
            totalMass += cell.massFloat
            aliveCount++
        }

        // 2. 计算并更新视野中心坐标（全灭时沿用最后记录的中心点）
        val cx: Float
        val cy: Float
        if (aliveCount == 0) {
            cx = playerEntity.lastCenterX
            cy = playerEntity.lastCenterY
            minX = cx
            maxX = cx
            minY = cy
            maxY = cy
        } else {
            cx = (minX + maxX) * 0.5f
            cy = (minY + maxY) * 0.5f
            playerEntity.lastCenterX = cx
            playerEntity.lastCenterY = cy
        }

        // 3. 按总质量动态缩放视口边距并从空间网格查询可见实体集合
        val halfWidth = (560f + 22f * sqrt(totalMass.coerceAtLeast(20f))).coerceAtMost(MAX_HALF_WIDTH)
        val halfHeight = halfWidth * 0.65f
        val queryMinX = (minX - halfWidth - VIEW_MARGIN).coerceAtLeast(0f)
        val queryMaxX = (maxX + halfWidth + VIEW_MARGIN).coerceAtMost(state.mapSize.toFloat())
        val queryMinY = (minY - halfHeight - VIEW_MARGIN).coerceAtLeast(0f)
        val queryMaxY = (maxY + halfHeight + VIEW_MARGIN).coerceAtMost(state.mapSize.toFloat())

        val visibleSet = HashSet<Long>(128)
        state.aoiGrid.queryRect(queryMinX, queryMinY, queryMaxX, queryMaxY, visibleSet)
        return visibleSet
    }
}
