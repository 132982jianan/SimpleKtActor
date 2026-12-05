package game.common.db.model

import game.proto.FishStatsBrief
import kotlinx.serialization.Serializable

/**
 * 玩家多人在线捕鱼独立战绩统计模型（内嵌于 DbPlayer）。
 */
@Serializable
data class FishPlayerStats(
    val totalCaught: Long = 0L,
    val bossCaught: Int = 0,
    val totalBulletsFired: Long = 0L,
    val totalBeansEarned: Long = 0L,
    val maxSingleReward: Long = 0L,
) {
    fun toProto(): FishStatsBrief {
        return FishStatsBrief.newBuilder()
            .setTotalCaught(totalCaught)
            .setBossCaught(bossCaught)
            .setTotalBulletsFired(totalBulletsFired)
            .setTotalBeansEarned(totalBeansEarned)
            .setMaxSingleReward(maxSingleReward)
            .build()
    }
}
