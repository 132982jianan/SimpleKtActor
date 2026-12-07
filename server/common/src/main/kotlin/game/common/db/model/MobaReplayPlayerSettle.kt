package game.common.db.model

import game.proto.HeadProfile
import game.proto.MobaPlayerSettleInfo
import kotlinx.serialization.Serializable

/**
 * 英雄峡谷回放中单个席位的终局战绩与出装结算记录（内嵌于 DbMobaReplay）。
 */
@Serializable
data class MobaReplayPlayerSettle(
    val seat: Int,
    val team: Int,
    val isBot: Boolean,
    val playerId: Long,
    val nickname: String,
    val avatarId: Int = 1,
    val frameId: Int = 1,
    val heroId: Int,
    val heroLevel: Int = 1,
    val kills: Int = 0,
    val deaths: Int = 0,
    val assists: Int = 0,
    val creepScore: Int = 0,
    val totalGold: Int = 0,
    val heroDamage: Int = 0,
    val towersDestroyed: Int = 0,
    val items: List<Int> = emptyList(),
    val isMvp: Boolean = false,
    val beansDelta: Long = 0L,
    val scoreDelta: Int = 0,
    val newBeans: Long = 0L,
    val newScore: Int = 0,
) {
    fun toProto(): MobaPlayerSettleInfo {
        return MobaPlayerSettleInfo.newBuilder()
            .setSeat(seat)
            .setTeam(team)
            .setIsBot(isBot)
            .setPlayerId(playerId)
            .setNickname(nickname)
            .setHead(
                HeadProfile.newBuilder()
                    .setAvatarId(avatarId)
                    .setFrameId(frameId)
                    .build(),
            )
            .setHeroId(heroId)
            .setHeroLevel(heroLevel)
            .setKills(kills)
            .setDeaths(deaths)
            .setAssists(assists)
            .setCreepScore(creepScore)
            .setTotalGold(totalGold)
            .setHeroDamage(heroDamage)
            .setTowersDestroyed(towersDestroyed)
            .addAllItems(items)
            .setIsMvp(isMvp)
            .setBeansDelta(beansDelta)
            .setScoreDelta(scoreDelta)
            .setNewBeans(newBeans)
            .setNewScore(newScore)
            .build()
    }
}
