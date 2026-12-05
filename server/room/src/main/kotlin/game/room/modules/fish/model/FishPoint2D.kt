package game.room.modules.fish.model

import game.proto.FishPoint

/**
 * 1280x720 捕鱼逻辑坐标系中的二维坐标/向量值对象。
 */
data class FishPoint2D(
    val x: Double,
    val y: Double,
) {
    fun toProto(): FishPoint {
        return FishPoint.newBuilder()
            .setX(x.toFloat())
            .setY(y.toFloat())
            .build()
    }
}
