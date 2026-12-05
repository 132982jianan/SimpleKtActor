package game.common.db.model

import game.proto.MjStatsBrief
import kotlinx.serialization.Serializable

/**
 * 玩家经典大众麻将独立战绩统计模型（内嵌于 DbPlayer）。
 */
@Serializable
data class MjPlayerStats(
    val wins: Int = 0,
    val losses: Int = 0,
    val draws: Int = 0,
    val zimoWins: Int = 0,
    val dianpaoWins: Int = 0,
    val dianpaoCount: Int = 0,
    val maxFan: Int = 0,
    val maxMultiplier: Int = 0,
) {
    fun toProto(): MjStatsBrief {
        return MjStatsBrief.newBuilder()
            .setWins(wins)
            .setLosses(losses)
            .setDraws(draws)
            .setZimoWins(zimoWins)
            .setDianpaoWins(dianpaoWins)
            .setDianpaoCount(dianpaoCount)
            .setMaxFan(maxFan)
            .setMaxMultiplier(maxMultiplier)
            .build()
    }
}
