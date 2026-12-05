package game.center.modules.fishroommgr.model

import game.common.nacos.NodeId
import game.proto.FishRoomBrief

/**
 * Center 内存维护的单个活跃捕鱼房间摘要索引。
 */
data class FishRoomSummary(
    val roomId: Long,
    val roomNodeId: NodeId,
    val tierId: Int,
    val maxSeats: Int,
    val maxSpectators: Int,
    var seatedCount: Int = 0,
    var spectatorCount: Int = 0,
    val createdAt: Long,
) {
    fun totalPlayers(): Int {
        return seatedCount + spectatorCount
    }

    fun toBriefProto(): FishRoomBrief {
        return FishRoomBrief.newBuilder()
            .setRoomId(roomId)
            .setTierId(tierId)
            .setSeatedCount(seatedCount)
            .setMaxSeats(maxSeats)
            .setSpectatorCount(spectatorCount)
            .setMaxSpectators(maxSpectators)
            .build()
    }
}
