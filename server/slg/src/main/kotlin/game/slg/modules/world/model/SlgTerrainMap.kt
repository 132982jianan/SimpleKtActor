package game.slg.modules.world.model

import game.common.modules.slg.config.SlgConfigModule
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 确定性 600×600 SLG 大地图地形位图（45KB 紧凑只读内存，零锁高并发读取）。
 * 包含三层同心生态带（Zone 1 外环安全区 / Zone 2 中环争夺区 / Zone 3 核心王座区）、
 * 固定雪顶山脉带、蜿蜒碧水河道与石桥关隘通行咽喉（远程弓/法可隔河攻击，近战步/骑须绕桥过河）。
 */
class SlgTerrainMap(
    val mapSize: Int = SlgConfigModule.mapSize,
) {
    companion object {
        const val TERRAIN_PLAIN = 0
        const val TERRAIN_FOREST = 1
        const val TERRAIN_MOUNTAIN = 2
        const val TERRAIN_RIVER = 3
        const val TERRAIN_BRIDGE = 4
        const val TERRAIN_ROAD = 5
    }

    // 每格 1 byte 存储地形类型（600*600 = 360KB，读写 O(1)）
    private val tileTypes = ByteArray(mapSize * mapSize)

    init {
        generateDeterministicTerrain()
    }

    private fun generateDeterministicTerrain() {
        val center = mapSize / 2
        for (y in 0 until mapSize) {
            for (x in 0 until mapSize) {
                val tileIndex = y * mapSize + x
                val dx = x - center
                val dy = y - center
                val chebyshev = maxOf(abs(dx), abs(dy))

                // 中心帝国王座 12x12 广场与四向主干石板路保证畅通
                if (chebyshev <= 14) {
                    tileTypes[tileIndex] = TERRAIN_PLAIN.toByte()
                    continue
                }
                if (abs(dx) <= 2 || abs(dy) <= 2) {
                    tileTypes[tileIndex] = TERRAIN_ROAD.toByte()
                    continue
                }

                // 蜿蜒双环护城河（距中心约 85 格与 185 格），在主干道与 45° 方位架设宽石桥
                val radial = kotlin.math.hypot(dx.toDouble(), dy.toDouble())
                val angle = kotlin.math.atan2(dy.toDouble(), dx.toDouble())
                val meander = sin(angle * 4.0) * 10.0 + cos(angle * 3.0) * 6.0
                val onInnerRiver = abs(radial - (88.0 + meander)) < 2.3
                val onOuterRiver = abs(radial - (195.0 - meander * 0.8)) < 2.2
                if (onInnerRiver || onOuterRiver) {
                    val onDiagonalBridge = abs(abs(dx) - abs(dy)) <= 4
                    tileTypes[tileIndex] = if (onDiagonalBridge) {
                        TERRAIN_BRIDGE.toByte()
                    } else {
                        TERRAIN_RIVER.toByte()
                    }
                    continue
                }

                // 确定性雪顶山脉阻挡簇（避开主路、桥梁与最外环安全出生带核心区）
                val noise = sin(x * 0.055 + y * 0.032) * cos(x * 0.028 - y * 0.061)
                if (noise > 0.78 && chebyshev in 35..(center - 20)) {
                    tileTypes[tileIndex] = TERRAIN_MOUNTAIN.toByte()
                    continue
                }

                // 森林地貌（可通行，仅作视觉生态分层）
                if (noise < -0.35) {
                    tileTypes[tileIndex] = TERRAIN_FOREST.toByte()
                } else {
                    tileTypes[tileIndex] = TERRAIN_PLAIN.toByte()
                }
            }
        }
    }

    fun isInBounds(x: Int, y: Int): Boolean {
        return x in 0 until mapSize && y in 0 until mapSize
    }

    fun getTerrainType(x: Int, y: Int): Int {
        if (!isInBounds(x, y)) {
            return TERRAIN_MOUNTAIN
        }
        return tileTypes[y * mapSize + x].toInt()
    }

    /** 地面近战与常规部队是否可通行（山脉与未架桥河道不可通行）。 */
    fun isWalkable(x: Int, y: Int): Boolean {
        if (!isInBounds(x, y)) {
            return false
        }
        val terrainType = tileTypes[y * mapSize + x].toInt()
        return terrainType != TERRAIN_MOUNTAIN && terrainType != TERRAIN_RIVER
    }

    /** 检查 footprint x footprint 区域是否全部可建筑落格。 */
    fun isAreaBuildable(anchorX: Int, anchorY: Int, footprint: Int): Boolean {
        for (dy in 0 until footprint) {
            for (dx in 0 until footprint) {
                if (!isWalkable(anchorX + dx, anchorY + dy)) {
                    return false
                }
            }
        }
        return true
    }

    /** 返回所属生态资源带：1=外环安全区 2=中环争夺区 3=核心王座区。 */
    fun getZone(x: Int, y: Int): Int {
        val center = mapSize / 2
        val chebyshevDistance = maxOf(abs(x - center), abs(y - center))
        return when {
            chebyshevDistance <= 60 -> 3
            chebyshevDistance <= 150 -> 2
            else -> 1
        }
    }
}
