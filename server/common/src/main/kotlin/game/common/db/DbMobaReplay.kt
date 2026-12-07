package game.common.db

import game.common.db.model.MobaReplayPlayerSettle
import game.common.db.model.MobaReplaySeat
import game.common.mongo.DbDocument
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/**
 * 5v5 英雄峡谷终局帧同步回放持久化文档（集合名：MobaReplay），72 逻辑小时后过期清理。
 * 稀疏非空帧流经 Protobuf + GZIP 压缩存于 sparseFramesPayload；摘要列表查询时通过投影排除该字段。
 */
@Serializable
data class DbMobaReplay(
    override val _id: Long,
    val roomId: Long,
    val modeType: Int,
    val aiDifficulty: Int,
    val matchSeed: Int,
    val tickMs: Int = 50,
    val configVersion: Int = 1,
    val totalFrames: Int,
    val durationSec: Int,
    val winnerTeam: Int,
    val endReason: Int,
    val mvpPlayerId: Long = 0L,
    val mvpSeat: Int = -1,
    val humanPlayerIds: List<Long> = emptyList(),
    val seats: List<MobaReplaySeat> = emptyList(),
    val settleList: List<MobaReplayPlayerSettle> = emptyList(),
    val sparseFramesPayload: ByteArray = ByteArray(0),
    @Contextual val finishedAt: Instant,
) : DbDocument<Long> {
    override fun equals(other: Any?): Boolean {
        if (this === other) {
            return true
        }
        if (other !is DbMobaReplay) {
            return false
        }
        return _id == other._id &&
            roomId == other.roomId &&
            modeType == other.modeType &&
            aiDifficulty == other.aiDifficulty &&
            matchSeed == other.matchSeed &&
            tickMs == other.tickMs &&
            configVersion == other.configVersion &&
            totalFrames == other.totalFrames &&
            durationSec == other.durationSec &&
            winnerTeam == other.winnerTeam &&
            endReason == other.endReason &&
            mvpPlayerId == other.mvpPlayerId &&
            mvpSeat == other.mvpSeat &&
            humanPlayerIds == other.humanPlayerIds &&
            seats == other.seats &&
            settleList == other.settleList &&
            sparseFramesPayload.contentEquals(other.sparseFramesPayload) &&
            finishedAt == other.finishedAt
    }

    override fun hashCode(): Int {
        var result = _id.hashCode()
        result = 31 * result + roomId.hashCode()
        result = 31 * result + totalFrames
        result = 31 * result + sparseFramesPayload.contentHashCode()
        result = 31 * result + finishedAt.hashCode()
        return result
    }
}
