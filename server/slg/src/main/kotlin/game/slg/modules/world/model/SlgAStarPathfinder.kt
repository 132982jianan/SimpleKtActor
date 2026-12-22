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
        var currentX = x0
        var currentY = y0
        val dx = abs(x1 - x0)
        val dy = abs(y1 - y0)
        val stepX = if (x0 < x1) 1 else -1
        val stepY = if (y0 < y1) 1 else -1
        var error = dx - dy
        while (true) {
            if ((currentX != x0 || currentY != y0) && (currentX != x1 || currentY != y1)) {
                if (!terrain.isWalkable(currentX, currentY)) {
                    return false
                }
            }
            if (currentX == x1 && currentY == y1) {
                return true
            }
            val doubleError = error * 2
            if (doubleError > -dy) {
                error -= dy
                currentX += stepX
            }
            if (doubleError < dx) {
                error += dx
                currentY += stepY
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
        var bestHeuristic = octileHeuristic(startX, startY, goalX, goalY)
        var expanded = 0

        while (openHeap.isNotEmpty() && expanded < MAX_ASTAR_EXPAND) {
            val current = openHeap.poll()
            val currentKey = current[1].toInt()
            if (!closedSet.add(currentKey)) {
                continue
            }
            if (currentKey == goalKey) {
                return reconstruct(key2ParentMap, goalKey, mapSize)
            }
            expanded++
            val currentX = currentKey % mapSize
            val currentY = currentKey / mapSize
            val currentGScore = key2GScoreMap[currentKey] ?: continue

            for (directionIndex in 0 until 8) {
                val nextX = currentX + dirX[directionIndex]
                val nextY = currentY + dirY[directionIndex]
                if (!terrain.isInBounds(nextX, nextY)) {
                    continue
                }
                val nextKey = nextY * mapSize + nextX
                if (nextKey in closedSet) {
                    continue
                }
                if (nextKey != goalKey && !terrain.isWalkable(nextX, nextY)) {
                    continue
                }
                // 防止斜向穿山角
                if (directionIndex >= 4 && (!terrain.isWalkable(currentX + dirX[directionIndex], currentY) || !terrain.isWalkable(currentX, currentY + dirY[directionIndex]))) {
                    continue
                }
                val tentativeGScore = currentGScore + dirCost[directionIndex]
                val previousGScore = key2GScoreMap[nextKey]
                if (previousGScore == null || tentativeGScore < previousGScore) {
                    key2GScoreMap[nextKey] = tentativeGScore
                    key2ParentMap[nextKey] = currentKey
                    val heuristic = octileHeuristic(nextX, nextY, goalX, goalY)
                    if (heuristic < bestHeuristic) {
                        bestHeuristic = heuristic
                        bestKey = nextKey
                    }
                    openHeap.add(longArrayOf((tentativeGScore + heuristic).toLong(), nextKey.toLong()))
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
        var anchorIndex = 0
        result.add(rawPath[0])
        while (anchorIndex < rawPath.size - 1) {
            var farthest = anchorIndex + 1
            for (probe in rawPath.size - 1 downTo anchorIndex + 2) {
                if (hasLineOfSight(terrain, rawPath[anchorIndex].x, rawPath[anchorIndex].y, rawPath[probe].x, rawPath[probe].y)) {
                    farthest = probe
                    break
                }
            }
            result.add(rawPath[farthest])
            anchorIndex = farthest
        }
        return result
    }

    private fun reconstruct(parentMap: Map<Int, Int>, endKey: Int, mapSize: Int): List<SlgTilePoint> {
        val reversed = ArrayList<SlgTilePoint>()
        var currentKey: Int? = endKey
        while (currentKey != null) {
            reversed.add(SlgTilePoint(currentKey % mapSize, currentKey / mapSize))
            currentKey = parentMap[currentKey]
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
