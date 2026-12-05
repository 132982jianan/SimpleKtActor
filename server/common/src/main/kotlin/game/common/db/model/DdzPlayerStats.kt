package game.common.db.model

import game.proto.DdzStatsBrief
import kotlinx.serialization.Serializable

/**
 * 玩家斗地主独立战绩统计模型（内嵌于 DbPlayer）。
 */
@Serializable
data class DdzPlayerStats(
    val wins: Int = 0,
    val losses: Int = 0,
    val landlordWins: Int = 0,
    val landlordGames: Int = 0,
    val farmerWins: Int = 0,
    val farmerGames: Int = 0,
    val springCount: Int = 0,
    val maxMultiplier: Int = 0,
) {
    fun toProto(): DdzStatsBrief {
        return DdzStatsBrief.newBuilder()
            .setWins(wins)
            .setLosses(losses)
            .setLandlordWins(landlordWins)
            .setLandlordGames(landlordGames)
            .setFarmerWins(farmerWins)
            .setFarmerGames(farmerGames)
            .setSpringCount(springCount)
            .setMaxMultiplier(maxMultiplier)
            .build()
    }
}
