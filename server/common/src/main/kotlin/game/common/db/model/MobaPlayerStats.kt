package game.common.db.model

import game.proto.MobaStatsBrief
import kotlinx.serialization.Serializable

/**
 * 5v5 英雄峡谷（帧同步 MOBA）个人战绩与每日人机奖励计数（内嵌于 DbPlayer）。
 */
@Serializable
data class MobaPlayerStats(
    val pvpWins: Int = 0,
    val pvpLosses: Int = 0,
    val botWins: Int = 0,
    val botLosses: Int = 0,
    val customGames: Int = 0,
    val totalKills: Int = 0,
    val totalDeaths: Int = 0,
    val totalAssists: Int = 0,
    val mvpCount: Int = 0,
    val towersDestroyed: Int = 0,
    val maxKillsInGame: Int = 0,
    val lastBotRewardDay: String = "",
    val botRewardCountToday: Int = 0,
) {
    fun toProto(): MobaStatsBrief {
        return MobaStatsBrief.newBuilder()
            .setPvpWins(pvpWins)
            .setPvpLosses(pvpLosses)
            .setBotWins(botWins)
            .setBotLosses(botLosses)
            .setCustomGames(customGames)
            .setTotalKills(totalKills)
            .setTotalDeaths(totalDeaths)
            .setTotalAssists(totalAssists)
            .setMvpCount(mvpCount)
            .setTowersDestroyed(towersDestroyed)
            .setMaxKillsInGame(maxKillsInGame)
            .build()
    }
}
