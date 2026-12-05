package game.room.modules.fish.model

import game.common.nacos.NodeId
import game.proto.FishSeatInfo
import game.proto.PlayerBrief
import game.rpc.proto.FishRoomSessionStats

/**
 * 捕鱼房间单个炮台座位状态（座位号固定 0..3，持有托管子弹、待批量回写收益与本场战报统计）。
 */
data class FishSeatState(
    val seat: Int,
    val playerId: Long,
    var gameNodeId: NodeId,
    var brief: PlayerBrief,
    var cannonLevel: Int,
    var aimAngle: Float,
    var escrowedBullets: Long,
    var online: Boolean = true,
    var lastFireSceneTimeMs: Long = 0L,
    var lastActivitySceneTimeMs: Long = 0L,
    var disconnectExpireSceneTimeMs: Long = 0L,
    var disconnectExpireLogicalMs: Long = 0L,
    var pendingBeans: Long = 0L,
    var pendingCaught: Int = 0,
    var pendingBossCaught: Int = 0,
    var pendingBulletsFired: Long = 0L,
    var pendingMaxSingleReward: Long = 0L,
    var sessionBulletsFired: Long = 0L,
    var sessionFishCaught: Int = 0,
    var sessionBossCaught: Int = 0,
    var sessionBeansEarned: Long = 0L,
) {
    fun toProto(): FishSeatInfo {
        return FishSeatInfo.newBuilder()
            .setSeat(seat)
            .setPlayerId(playerId)
            .setNickname(brief.nickname)
            .setHead(brief.head)
            .setCannonLevel(cannonLevel)
            .setAimAngle(aimAngle)
            .setBullets(escrowedBullets)
            .setBeans(brief.beans + pendingBeans)
            .setOnline(online)
            .setDisconnectExpireMs(disconnectExpireLogicalMs)
            .build()
    }

    fun toSessionStatsProto(tierId: Int, tierName: String): FishRoomSessionStats {
        return FishRoomSessionStats.newBuilder()
            .setTierId(tierId)
            .setTierName(tierName)
            .setBulletsFired(sessionBulletsFired)
            .setFishCaught(sessionFishCaught)
            .setBossCaught(sessionBossCaught)
            .setBeansEarned(sessionBeansEarned)
            .build()
    }

    fun hasPendingRewardFlush(): Boolean {
        return pendingBeans > 0L || pendingCaught > 0 || pendingBossCaught > 0 || pendingBulletsFired > 0L
    }
}
