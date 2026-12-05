package game.room.modules.fish.model

import game.proto.FishBulletInfo

/**
 * 捕鱼场景中单颗在飞炮弹实体（支持边界反射与线段-圆碰撞判定）。
 */
data class FishBulletState(
    val bulletId: Long,
    val ownerPlayerId: Long,
    val seat: Int,
    val cannonLevel: Int,
    val damage: Int,
    val radius: Double,
    var x: Double,
    var y: Double,
    var vx: Double,
    var vy: Double,
    var bouncesLeft: Int,
    val spawnSceneTimeMs: Long,
) {
    fun toProto(): FishBulletInfo {
        return FishBulletInfo.newBuilder()
            .setBulletId(bulletId)
            .setOwnerPlayerId(ownerPlayerId)
            .setSeat(seat)
            .setCannonLevel(cannonLevel)
            .setX(x.toFloat())
            .setY(y.toFloat())
            .setVx(vx.toFloat())
            .setVy(vy.toFloat())
            .setBouncesLeft(bouncesLeft)
            .setSpawnSceneTimeMs(spawnSceneTimeMs)
            .build()
    }
}
