package game.room.modules.fish.model

import game.common.nacos.NodeId
import game.proto.FishEntityInfo
import game.proto.FishPathData
import game.proto.FishPathType

/**
 * 捕鱼场景中单条存活鱼实体，路径由确定性参数与运动时间轴完全定义。
 */
data class FishEntityState(
    val fishId: Long,
    val speciesId: Int,
    val spawnMotionTimeMs: Long,
    val durationMs: Int,
    val pathType: FishPathType,
    val points: List<FishPoint2D>,
    val params: List<Double>,
    val radius: Double,
    val maxHp: Int,
    var hp: Int,
    val rewardBeans: Long,
    val rewardMode: Int,
    val specialType: Int,
    val isBoss: Boolean,
    val broadcastKill: Boolean,
    val playerId2DamageMap: MutableMap<Long, Int> = LinkedHashMap(),
    val playerId2NicknameMap: MutableMap<Long, String> = LinkedHashMap(),
    val playerId2GameNodeIdMap: MutableMap<Long, NodeId> = LinkedHashMap(),
) {
    fun toProto(): FishEntityInfo {
        val pathBuilder = FishPathData.newBuilder()
            .setPathType(pathType)
        for (point in points) {
            pathBuilder.addPoints(point.toProto())
        }
        for (param in params) {
            pathBuilder.addParams(param.toFloat())
        }
        return FishEntityInfo.newBuilder()
            .setFishId(fishId)
            .setSpeciesId(speciesId)
            .setSpawnMotionTimeMs(spawnMotionTimeMs)
            .setDurationMs(durationMs)
            .setPath(pathBuilder.build())
            .setMaxHp(maxHp)
            .setHp(hp)
            .setRewardBeans(rewardBeans)
            .build()
    }
}
