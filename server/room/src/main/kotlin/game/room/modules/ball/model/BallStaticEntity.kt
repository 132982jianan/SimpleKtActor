package game.room.modules.ball.model

import game.proto.BallEntityType

/**
 * 球球大作战非分身实体（多边形食物彩豆、玩家吐出的孢子、绿色荆棘刺球）。
 */
class BallStaticEntity(
    val entityId: Long,
    val type: BallEntityType,
    val ownerId: Long = 0L,
    val colorIndex: Int = 0,
    var x: Float,
    var y: Float,
    var vx: Float = 0f,
    var vy: Float = 0f,
    var stopAtMs: Long = 0L,
    var mass: Int,
    var radius: Float,
    var protectOwnerUntilMs: Long = 0L,
    var fedSporeCount: Int = 0,
    var bucketIndex: Int = -1,
) {
    fun isMoving(nowMs: Long): Boolean {
        return stopAtMs > nowMs && (vx != 0f || vy != 0f)
    }
}
