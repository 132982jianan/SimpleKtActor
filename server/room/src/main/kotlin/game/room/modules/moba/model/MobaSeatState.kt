package game.room.modules.moba.model

import game.common.nacos.NodeId
import game.proto.HeadProfile
import game.proto.MobaLoadSeatInfo
import game.proto.MobaSeatInit
import game.proto.MobaSelectSeatInfo
import game.proto.PlayerBrief

/**
 * 5v5 英雄峡谷单个席位状态（固定 0~4 蓝方，5~9 红方）。
 */
data class MobaSeatState(
    val seat: Int,
    val team: Int,
    val roleSlot: Int,
    val isBot: Boolean,
    val playerId: Long,
    var gameNodeId: NodeId?,
    var brief: PlayerBrief,
    var heroId: Int = 0,
    var summonerD: Int = 1,
    var summonerF: Int = 2,
    var locked: Boolean = false,
    var loadProgress: Int = 0,
    var ready: Boolean = false,
    var online: Boolean = true,
    var aiTakeover: Boolean = false,
    var disconnectAtMs: Long = 0L,
    var pendingResumeFromAi: Boolean = false,
) {
    fun nickname(): String {
        return brief.nickname
    }

    fun headProfile(): HeadProfile {
        return if (brief.hasHead()) {
            brief.head
        } else {
            HeadProfile.newBuilder().setAvatarId(1).setFrameId(1).build()
        }
    }

    fun toSelectProto(): MobaSelectSeatInfo {
        return MobaSelectSeatInfo.newBuilder()
            .setSeat(seat)
            .setTeam(team)
            .setRoleSlot(roleSlot)
            .setIsBot(isBot)
            .setPlayerId(playerId)
            .setNickname(nickname())
            .setHead(headProfile())
            .setHeroId(heroId)
            .setSummonerD(summonerD)
            .setSummonerF(summonerF)
            .setLocked(locked)
            .build()
    }

    fun toLoadProto(): MobaLoadSeatInfo {
        return MobaLoadSeatInfo.newBuilder()
            .setSeat(seat)
            .setTeam(team)
            .setRoleSlot(roleSlot)
            .setIsBot(isBot)
            .setPlayerId(playerId)
            .setNickname(nickname())
            .setHead(headProfile())
            .setHeroId(heroId)
            .setSummonerD(summonerD)
            .setSummonerF(summonerF)
            .setLoadProgress(loadProgress)
            .setReady(ready)
            .build()
    }

    fun toSeatInitProto(): MobaSeatInit {
        return MobaSeatInit.newBuilder()
            .setSeat(seat)
            .setTeam(team)
            .setRoleSlot(roleSlot)
            .setIsBot(isBot)
            .setPlayerId(playerId)
            .setNickname(nickname())
            .setHead(headProfile())
            .setHeroId(heroId)
            .setSummonerD(summonerD)
            .setSummonerF(summonerF)
            .build()
    }
}
