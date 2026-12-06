package game.common.db.model

import game.proto.GomokuStatsBrief
import kotlinx.serialization.Serializable

/**
 * 玩家经典五子棋独立战绩统计模型（内嵌于 DbPlayer）。
 */
@Serializable
data class GomokuPlayerStats(
    val wins: Int = 0,
    val losses: Int = 0,
    val draws: Int = 0,
) {
    fun toProto(): GomokuStatsBrief {
        return GomokuStatsBrief.newBuilder()
            .setWins(wins)
            .setLosses(losses)
            .setDraws(draws)
            .build()
    }
}
