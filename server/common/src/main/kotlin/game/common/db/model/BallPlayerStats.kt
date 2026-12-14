package game.common.db.model

import game.proto.BallStatsBrief
import kotlinx.serialization.Serializable

/**
 * 球球大作战个人战绩统计内嵌模型（保存在 DbPlayer.ballStats）。
 */
@Serializable
data class BallPlayerStats(
    val games: Int = 0,
    val firstPlaceCount: Int = 0,
    val top3Count: Int = 0,
    val totalKills: Int = 0,
    val bestMass: Int = 0,
    val totalFoodsEaten: Long = 0L,
) {
    fun toProto(): BallStatsBrief {
        return BallStatsBrief.newBuilder()
            .setGames(games)
            .setFirstPlaceCount(firstPlaceCount)
            .setTop3Count(top3Count)
            .setTotalKills(totalKills)
            .setBestMass(bestMass)
            .setTotalFoodsEaten(totalFoodsEaten)
            .build()
    }
}
