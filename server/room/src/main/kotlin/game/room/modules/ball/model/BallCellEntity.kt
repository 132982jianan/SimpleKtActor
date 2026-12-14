package game.room.modules.ball.model

import kotlin.math.sqrt

/**
 * 球球大作战玩家或 AI 的单个分身球实体。
 */
class BallCellEntity(
    val entityId: Long,
    val ownerId: Long,
    val ownerName: String,
    val colorIndex: Int,
    val isBot: Boolean,
    var x: Float,
    var y: Float,
    var vx: Float = 0f,
    var vy: Float = 0f,
    var dashVx: Float = 0f,
    var dashVy: Float = 0f,
    var dashEndMs: Long = 0L,
    var massFloat: Float,
    var mergeAtMs: Long = 0L,
    var shieldUntilMs: Long = 0L,
    var bucketIndex: Int = -1,
) {
    val mass: Int
        get() = massFloat.toInt().coerceAtLeast(1)

    var radius: Float = computeRadius(massFloat)

    fun refreshRadius() {
        radius = computeRadius(massFloat)
    }

    companion object {
        fun computeRadius(mass: Float): Float {
            return 12f + 4.2f * sqrt(mass.coerceAtLeast(1f))
        }
    }
}
