package game.common.db.model

import game.proto.HeadProfile
import game.proto.MobaSeatInit
import kotlinx.serialization.Serializable

/**
 * 英雄峡谷回放中单个席位的开局确定性初始化快照（内嵌于 DbMobaReplay）。
 */
@Serializable
data class MobaReplaySeat(
    val seat: Int,
    val team: Int,
    val roleSlot: Int,
    val isBot: Boolean,
    val playerId: Long,
    val nickname: String,
    val avatarId: Int = 1,
    val frameId: Int = 1,
    val heroId: Int,
    val summonerD: Int = 1,
    val summonerF: Int = 2,
) {
    fun toProto(): MobaSeatInit {
        return MobaSeatInit.newBuilder()
            .setSeat(seat)
            .setTeam(team)
            .setRoleSlot(roleSlot)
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
            .setSummonerD(summonerD)
            .setSummonerF(summonerF)
            .build()
    }
}
