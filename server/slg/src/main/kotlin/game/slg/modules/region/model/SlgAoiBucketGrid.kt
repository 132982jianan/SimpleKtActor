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
    private val cells: Array<SlgAoiCell> = Array(cellsPerSide * cellsPerSide) { idx ->
        SlgAoiCell(idx % cellsPerSide, idx / cellsPerSide)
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
        val cx = localX / cellSize
        val cy = localY / cellSize
        return cy * cellsPerSide + cx
    }

    fun getCell(cellIndex: Int): SlgAoiCell {
        return cells[cellIndex]
    }

    fun getCellForWorld(worldX: Int, worldY: Int): SlgAoiCell {
        return cells[cellIndexForWorld(worldX, worldY)]
    }

    /** 列出指定世界矩形视口（含 +10 格滞后缓冲）与本 Region 相交的全部桶索引。 */
    fun resolveCoveredCellIndices(minX: Int, minY: Int, maxX: Int, maxY: Int): Set<Int> {
        val rMaxX = minWorldX + regionSize - 1
        val rMaxY = minWorldY + regionSize - 1
        val clampMinX = maxOf(minX, minWorldX)
        val clampMinY = maxOf(minY, minWorldY)
        val clampMaxX = minOf(maxX, rMaxX)
        val clampMaxY = minOf(maxY, rMaxY)
        if (clampMinX > clampMaxX || clampMinY > clampMaxY) {
            return emptySet()
        }
        val cMinX = (clampMinX - minWorldX) / cellSize
        val cMaxX = (clampMaxX - minWorldX) / cellSize
        val cMinY = (clampMinY - minWorldY) / cellSize
        val cMaxY = (clampMaxY - minWorldY) / cellSize
        val result = LinkedHashSet<Int>((cMaxX - cMinX + 1) * (cMaxY - cMinY + 1))
        for (cy in cMinY..cMaxY) {
            for (cx in cMinX..cMaxX) {
                result.add(cy * cellsPerSide + cx)
            }
        }
        return result
    }

    /** 使用 DDA/Bresenham 光栅化计算整条折线在本 Region 内穿越的所有 20×20 AOI 桶索引。 */
    fun rasterizeLineCellsInRegion(waypoints: List<SlgTilePoint>): Set<Int> {
        if (waypoints.isEmpty()) {
            return emptySet()
        }
        val rMaxX = minWorldX + regionSize - 1
        val rMaxY = minWorldY + regionSize - 1
        val covered = LinkedHashSet<Int>()
        if (waypoints.size == 1) {
            val pt = waypoints[0]
            if (pt.x in minWorldX..rMaxX && pt.y in minWorldY..rMaxY) {
                covered.add(cellIndexForWorld(pt.x, pt.y))
            }
            return covered
        }
        for (i in 0 until waypoints.size - 1) {
            val a = waypoints[i]
            val b = waypoints[i + 1]
            val steps = maxOf(abs(b.x - a.x), abs(b.y - a.y), 1)
            val stepIncrement = maxOf(1, cellSize / 4)
            var step = 0
            while (step <= steps) {
                val t = step.toDouble() / steps.toDouble()
                val wx = (a.x + (b.x - a.x) * t).toInt()
                val wy = (a.y + (b.y - a.y) * t).toInt()
                if (wx in minWorldX..rMaxX && wy in minWorldY..rMaxY) {
                    covered.add(cellIndexForWorld(wx, wy))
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
        for (idx in oldCells - newCells) {
            cells[idx].passingLineIds.remove(overlay.troopId)
        }
        for (idx in newCells - oldCells) {
            cells[idx].passingLineIds.add(overlay.troopId)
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
        for (idx in oldCells) {
            cells[idx].passingLineIds.remove(troopId)
        }
        return watchers
    }

    fun collectWatchers(cellIndices: Collection<Int>): Set<Long> {
        if (cellIndices.isEmpty()) {
            return emptySet()
        }
        val watchers = LinkedHashSet<Long>()
        for (idx in cellIndices) {
            watchers.addAll(cells[idx].watcherPlayerIds)
        }
        return watchers
    }

    fun watchersOfWorldPos(worldX: Int, worldY: Int): Set<Long> {
        return cells[cellIndexForWorld(worldX, worldY)].watcherPlayerIds.toSet()
    }
}
