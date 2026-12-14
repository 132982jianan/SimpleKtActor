package game.room.modules.ball.model

import kotlin.math.ceil

/**
 * 纯 Kotlin 扁平一维数组动态空间网格 AOI 数据结构（cellSize = 200），支持 O(1) 桶迁移与零额外装箱矩形查询。
 */
class BallAoiGrid(
    val mapSize: Int,
    val cellSize: Int = DEFAULT_CELL_SIZE,
) {
    companion object {
        const val DEFAULT_CELL_SIZE = 200
    }

    val gridDim: Int = ceil(mapSize.toDouble() / cellSize.toDouble()).toInt().coerceAtLeast(1)
    private val buckets: Array<HashSet<Long>> = Array(gridDim * gridDim) { HashSet(16) }

    fun bucketIndexOf(x: Float, y: Float): Int {
        val col = (x / cellSize).toInt().coerceIn(0, gridDim - 1)
        val row = (y / cellSize).toInt().coerceIn(0, gridDim - 1)
        return row * gridDim + col
    }

    fun insert(entityId: Long, x: Float, y: Float): Int {
        val index = bucketIndexOf(x, y)
        buckets[index].add(entityId)
        return index
    }

    fun remove(entityId: Long, bucketIndex: Int) {
        if (bucketIndex in buckets.indices) {
            buckets[bucketIndex].remove(entityId)
        }
    }

    fun move(entityId: Long, oldBucketIndex: Int, newX: Float, newY: Float): Int {
        val newBucketIndex = bucketIndexOf(newX, newY)
        if (newBucketIndex == oldBucketIndex) {
            return oldBucketIndex
        }
        if (oldBucketIndex in buckets.indices) {
            buckets[oldBucketIndex].remove(entityId)
        }
        buckets[newBucketIndex].add(entityId)
        return newBucketIndex
    }

    fun queryRect(minX: Float, minY: Float, maxX: Float, maxY: Float, outSet: MutableSet<Long>) {
        val minCol = (minX / cellSize).toInt().coerceIn(0, gridDim - 1)
        val maxCol = (maxX / cellSize).toInt().coerceIn(0, gridDim - 1)
        val minRow = (minY / cellSize).toInt().coerceIn(0, gridDim - 1)
        val maxRow = (maxY / cellSize).toInt().coerceIn(0, gridDim - 1)
        for (row in minRow..maxRow) {
            val rowOffset = row * gridDim
            for (col in minCol..maxCol) {
                val bucket = buckets[rowOffset + col]
                if (bucket.isNotEmpty()) {
                    outSet.addAll(bucket)
                }
            }
        }
    }

    fun queryCircle(cx: Float, cy: Float, radius: Float, outSet: MutableSet<Long>) {
        queryRect(cx - radius, cy - radius, cx + radius, cy + radius, outSet)
    }

    fun totalEntityCount(): Int {
        var count = 0
        for (bucket in buckets) {
            count += bucket.size
        }
        return count
    }
}
