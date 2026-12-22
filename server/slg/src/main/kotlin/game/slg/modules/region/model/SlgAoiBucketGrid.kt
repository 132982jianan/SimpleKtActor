package game.slg.modules.region.model

import game.common.db.model.slg.SlgTilePoint
import game.common.modules.slg.config.SlgConfigModule
import kotlin.math.abs

/**
 * 单个 SlgRegionActor 内部 5×5=25 个 20×20 AOI 桶网格，支持：
 * 1) O(1) 视口裁剪与滞后防抖 Enter/Leave 差量计算；
 * 2) DDA/Bresenham 折线光栅化登记所有途径本 Region 的长距离行军光轨。
 */
class SlgAoiBucketGrid(
    val regionX: Int,
    val regionY: Int,
    val regionSize: Int = SlgConfigModule.regionSize,
    val cellSize: Int = SlgConfigModule.aoiCellSize,
) {
    val cellsPerSide: Int = regionSize / cellSize
    private val minWorldX: Int = regionX * regionSize
    private val minWorldY: Int = regionY * regionSize
    private val cells: Array<SlgAoiCell> = Array(cellsPerSide * cellsPerSide) { cellIndex ->
        SlgAoiCell(cellIndex % cellsPerSide, cellIndex / cellsPerSide)
    }

    // playerId -> 当前在该 Region 订阅的桶索引集合
    val playerId2CellIndexSetMap: MutableMap<Long, MutableSet<Int>> = linkedMapOf()

    // playerId -> 所在 Game 节点 ID
    val playerId2GameNodeIdMap: MutableMap<Long, Int> = linkedMapOf()

    // troopId -> 本 Region 缓存的穿格行军线及其覆盖桶索引集合
    val troopId2LineOverlayMap: MutableMap<Long, SlgLineOverlay> = linkedMapOf()
    val troopId2LineCellSetMap: MutableMap<Long, Set<Int>> = linkedMapOf()

    fun cellIndexForWorld(worldX: Int, worldY: Int): Int {
        val localX = (worldX - minWorldX).coerceIn(0, regionSize - 1)
        val localY = (worldY - minWorldY).coerceIn(0, regionSize - 1)
        val cellX = localX / cellSize
        val cellY = localY / cellSize
        return cellY * cellsPerSide + cellX
    }

    fun getCell(cellIndex: Int): SlgAoiCell {
        return cells[cellIndex]
    }

    fun getCellForWorld(worldX: Int, worldY: Int): SlgAoiCell {
        return cells[cellIndexForWorld(worldX, worldY)]
    }

    /** 列出指定世界矩形视口（含 +10 格滞后缓冲）与本 Region 相交的全部桶索引。 */
    fun resolveCoveredCellIndices(minX: Int, minY: Int, maxX: Int, maxY: Int): Set<Int> {
        val regionMaxX = minWorldX + regionSize - 1
        val regionMaxY = minWorldY + regionSize - 1
        val clampMinX = maxOf(minX, minWorldX)
        val clampMinY = maxOf(minY, minWorldY)
        val clampMaxX = minOf(maxX, regionMaxX)
        val clampMaxY = minOf(maxY, regionMaxY)
        if (clampMinX > clampMaxX || clampMinY > clampMaxY) {
            return emptySet()
        }
        val cellMinX = (clampMinX - minWorldX) / cellSize
        val cellMaxX = (clampMaxX - minWorldX) / cellSize
        val cellMinY = (clampMinY - minWorldY) / cellSize
        val cellMaxY = (clampMaxY - minWorldY) / cellSize
        val result = LinkedHashSet<Int>((cellMaxX - cellMinX + 1) * (cellMaxY - cellMinY + 1))
        for (cellY in cellMinY..cellMaxY) {
            for (cellX in cellMinX..cellMaxX) {
                result.add(cellY * cellsPerSide + cellX)
            }
        }
        return result
    }

    /** 使用 DDA/Bresenham 光栅化计算整条折线在本 Region 内穿越的所有 20×20 AOI 桶索引。 */
    fun rasterizeLineCellsInRegion(waypoints: List<SlgTilePoint>): Set<Int> {
        if (waypoints.isEmpty()) {
            return emptySet()
        }
        val regionMaxX = minWorldX + regionSize - 1
        val regionMaxY = minWorldY + regionSize - 1
        val covered = LinkedHashSet<Int>()
        if (waypoints.size == 1) {
            val point = waypoints[0]
            if (point.x in minWorldX..regionMaxX && point.y in minWorldY..regionMaxY) {
                covered.add(cellIndexForWorld(point.x, point.y))
            }
            return covered
        }
        for (i in 0 until waypoints.size - 1) {
            val startPoint = waypoints[i]
            val endPoint = waypoints[i + 1]
            val steps = maxOf(abs(endPoint.x - startPoint.x), abs(endPoint.y - startPoint.y), 1)
            val stepIncrement = maxOf(1, cellSize / 4)
            var step = 0
            while (step <= steps) {
                val ratio = step.toDouble() / steps.toDouble()
                val worldX = (startPoint.x + (endPoint.x - startPoint.x) * ratio).toInt()
                val worldY = (startPoint.y + (endPoint.y - startPoint.y) * ratio).toInt()
                if (worldX in minWorldX..regionMaxX && worldY in minWorldY..regionMaxY) {
                    covered.add(cellIndexForWorld(worldX, worldY))
                }
                if (step == steps) {
                    break
                }
                step = minOf(steps, step + stepIncrement)
            }
        }
        return covered
    }

    /** 登记或更新一条穿格行军线，返回受影响的观察者列表（进入观察者集合、离开观察者集合）。 */
    fun upsertPassingLine(overlay: SlgLineOverlay): Pair<Set<Long>, Set<Long>> {
        val oldCells = troopId2LineCellSetMap[overlay.troopId] ?: emptySet()
        val newCells = rasterizeLineCellsInRegion(overlay.waypoints)
        for (cellIndex in oldCells - newCells) {
            cells[cellIndex].passingLineIds.remove(overlay.troopId)
        }
        for (cellIndex in newCells - oldCells) {
            cells[cellIndex].passingLineIds.add(overlay.troopId)
        }
        if (newCells.isEmpty()) {
            troopId2LineOverlayMap.remove(overlay.troopId)
            troopId2LineCellSetMap.remove(overlay.troopId)
        } else {
            troopId2LineOverlayMap[overlay.troopId] = overlay
            troopId2LineCellSetMap[overlay.troopId] = newCells
        }
        val newWatchers = collectWatchers(newCells)
        val oldWatchers = collectWatchers(oldCells)
        return newWatchers to (oldWatchers - newWatchers)
    }

    /** 移除一条穿格行军线，返回需要收到 leaveLineIds 通知的观察者集合。 */
    fun removePassingLine(troopId: Long): Set<Long> {
        val oldCells = troopId2LineCellSetMap.remove(troopId) ?: return emptySet()
        troopId2LineOverlayMap.remove(troopId)
        val watchers = collectWatchers(oldCells)
        for (cellIndex in oldCells) {
            cells[cellIndex].passingLineIds.remove(troopId)
        }
        return watchers
    }

    fun collectWatchers(cellIndices: Collection<Int>): Set<Long> {
        if (cellIndices.isEmpty()) {
            return emptySet()
        }
        val watchers = LinkedHashSet<Long>()
        for (cellIndex in cellIndices) {
            watchers.addAll(cells[cellIndex].watcherPlayerIds)
        }
        return watchers
    }

    fun watchersOfWorldPos(worldX: Int, worldY: Int): Set<Long> {
        return cells[cellIndexForWorld(worldX, worldY)].watcherPlayerIds.toSet()
    }
}
