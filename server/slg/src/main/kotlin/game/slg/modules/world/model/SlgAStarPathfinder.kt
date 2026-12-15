package game.slg.modules.world.model

import game.common.db.model.slg.SlgTilePoint
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 纯 Kotlin 零 Native 依赖三段式 SLG 寻路器：
 * Step 1: Bresenham LOS 视线直线优先（90% 常规路径微秒级生成 2 点笔直光轨）
 * Step 2: 8 方向启发式网格 A* 真实绕障（自动寻路通过石桥与关隘绕开山河）
 * Step 3: String-Pulling 折点拉直抽稀（将锯齿格子路径平滑为 2~8 个自然拐点）
 */
object SlgAStarPathfinder {
    private const val MAX_ASTAR_EXPAND = 12_000
    private val dirX = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
    private val dirY = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)
    private val dirCost = intArrayOf(10, 10, 10, 10, 14, 14, 14, 14)

    /**
     * 计算起终点之间的最优行军拐点列表。
     * ignoreTerrain=true 时（高速斥候）直接走高空直线。
     */
    fun findPath(
        terrain: SlgTerrainMap,
        startX: Int,
        startY: Int,
        goalX: Int,
        goalY: Int,
        ignoreTerrain: Boolean = false,
    ): List<SlgTilePoint> {
        val clampedStartX = startX.coerceIn(0, terrain.mapSize - 1)
        val clampedStartY = startY.coerceIn(0, terrain.mapSize - 1)
        val clampedGoalX = goalX.coerceIn(0, terrain.mapSize - 1)
        val clampedGoalY = goalY.coerceIn(0, terrain.mapSize - 1)

        if (clampedStartX == clampedGoalX && clampedStartY == clampedGoalY) {
            return listOf(SlgTilePoint(clampedStartX, clampedStartY))
        }
        if (ignoreTerrain || hasLineOfSight(terrain, clampedStartX, clampedStartY, clampedGoalX, clampedGoalY)) {
            return listOf(
                SlgTilePoint(clampedStartX, clampedStartY),
                SlgTilePoint(clampedGoalX, clampedGoalY),
            )
        }

        val rawPath = runAStar(terrain, clampedStartX, clampedStartY, clampedGoalX, clampedGoalY)
        if (rawPath.size <= 2) {
            return rawPath
        }
        return simplifyWithStringPulling(terrain, rawPath)
    }

    /** Bresenham 视线无阻挡检测。 */
    fun hasLineOfSight(
        terrain: SlgTerrainMap,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
    ): Boolean {
        var cx = x0
        var cy = y0
        val dx = abs(x1 - x0)
        val dy = abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx - dy
        while (true) {
            if ((cx != x0 || cy != y0) && (cx != x1 || cy != y1)) {
                if (!terrain.isWalkable(cx, cy)) {
                    return false
                }
            }
            if (cx == x1 && cy == y1) {
                return true
            }
            val e2 = err * 2
            if (e2 > -dy) {
                err -= dy
                cx += sx
            }
            if (e2 < dx) {
                err += dx
                cy += sy
            }
        }
    }

    /** 计算整条路径折线的欧氏总长度（格）。 */
    fun totalDistance(waypoints: List<SlgTilePoint>): Double {
        if (waypoints.size < 2) {
            return 0.0
        }
        var sum = 0.0
        for (i in 0 until waypoints.size - 1) {
            sum += hypot(
                (waypoints[i + 1].x - waypoints[i].x).toDouble(),
                (waypoints[i + 1].y - waypoints[i].y).toDouble(),
            )
        }
        return sum
    }

    private fun runAStar(
        terrain: SlgTerrainMap,
        startX: Int,
        startY: Int,
        goalX: Int,
        goalY: Int,
    ): List<SlgTilePoint> {
        val mapSize = terrain.mapSize
        val startKey = startY * mapSize + startX
        val goalKey = goalY * mapSize + goalX

        val key2GScoreMap = HashMap<Int, Int>(512)
        val key2ParentMap = HashMap<Int, Int>(512)
        val closedSet = HashSet<Int>(512)
        // [fScore, tileKey]
        val openHeap = PriorityQueue<LongArray>(compareBy { it[0] })

        key2GScoreMap[startKey] = 0
        openHeap.add(longArrayOf(octileHeuristic(startX, startY, goalX, goalY).toLong(), startKey.toLong()))

        var bestKey = startKey
        var bestH = octileHeuristic(startX, startY, goalX, goalY)
        var expanded = 0

        while (openHeap.isNotEmpty() && expanded < MAX_ASTAR_EXPAND) {
            val current = openHeap.poll()
            val curKey = current[1].toInt()
            if (!closedSet.add(curKey)) {
                continue
            }
            if (curKey == goalKey) {
                return reconstruct(key2ParentMap, goalKey, mapSize)
            }
            expanded++
            val cx = curKey % mapSize
            val cy = curKey / mapSize
            val curG = key2GScoreMap[curKey] ?: continue

            for (d in 0 until 8) {
                val nx = cx + dirX[d]
                val ny = cy + dirY[d]
                if (!terrain.isInBounds(nx, ny)) {
                    continue
                }
                val nKey = ny * mapSize + nx
                if (nKey in closedSet) {
                    continue
                }
                if (nKey != goalKey && !terrain.isWalkable(nx, ny)) {
                    continue
                }
                // 防止斜向穿山角
                if (d >= 4 && (!terrain.isWalkable(cx + dirX[d], cy) || !terrain.isWalkable(cx, cy + dirY[d]))) {
                    continue
                }
                val tentativeG = curG + dirCost[d]
                val prevG = key2GScoreMap[nKey]
                if (prevG == null || tentativeG < prevG) {
                    key2GScoreMap[nKey] = tentativeG
                    key2ParentMap[nKey] = curKey
                    val h = octileHeuristic(nx, ny, goalX, goalY)
                    if (h < bestH) {
                        bestH = h
                        bestKey = nKey
                    }
                    openHeap.add(longArrayOf((tentativeG + h).toLong(), nKey.toLong()))
                }
            }
        }
        // 超预算回退至最接近点再补终点，确保绝不卡死寻路
        val partial = reconstruct(key2ParentMap, bestKey, mapSize).toMutableList()
        if (partial.lastOrNull()?.let { it.x != goalX || it.y != goalY } == true) {
            partial.add(SlgTilePoint(goalX, goalY))
        }
        return partial
    }

    private fun simplifyWithStringPulling(
        terrain: SlgTerrainMap,
        rawPath: List<SlgTilePoint>,
    ): List<SlgTilePoint> {
        val result = ArrayList<SlgTilePoint>()
        var anchorIdx = 0
        result.add(rawPath[0])
        while (anchorIdx < rawPath.size - 1) {
            var farthest = anchorIdx + 1
            for (probe in rawPath.size - 1 downTo anchorIdx + 2) {
                if (hasLineOfSight(terrain, rawPath[anchorIdx].x, rawPath[anchorIdx].y, rawPath[probe].x, rawPath[probe].y)) {
                    farthest = probe
                    break
                }
            }
            result.add(rawPath[farthest])
            anchorIdx = farthest
        }
        return result
    }

    private fun reconstruct(parentMap: Map<Int, Int>, endKey: Int, mapSize: Int): List<SlgTilePoint> {
        val reversed = ArrayList<SlgTilePoint>()
        var cur: Int? = endKey
        while (cur != null) {
            reversed.add(SlgTilePoint(cur % mapSize, cur / mapSize))
            cur = parentMap[cur]
        }
        reversed.reverse()
        return reversed
    }

    private fun octileHeuristic(x0: Int, y0: Int, x1: Int, y1: Int): Int {
        val dx = abs(x1 - x0)
        val dy = abs(y1 - y0)
        return 10 * (dx + dy) - 6 * minOf(dx, dy)
    }
}
