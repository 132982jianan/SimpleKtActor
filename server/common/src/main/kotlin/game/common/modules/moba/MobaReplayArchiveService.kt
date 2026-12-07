package game.common.modules.moba

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Projections
import com.mongodb.client.model.Sorts
import game.common.db.DbMobaReplay
import game.common.modules.moba.config.MobaConfigModule
import game.common.mongo.Db
import game.common.service.IService
import game.common.time.GameClock
import game.proto.MobaFrameData
import game.rpc.proto.MobaReplayFramesBundle
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Date
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.time.Duration.Companion.hours

/*
 功能：管理已结束 5v5 英雄峡谷帧同步对局的 MongoDB 压缩回放，统一处理压缩序列化、参与者查询与 72 逻辑小时过期清理。
 */
object MobaReplayArchiveService : IService {
    /*
     功能：计算当前生效的回放保留毫秒数（来自 GlobalConfig.mobaReplayRetentionHours，默认 72 小时）。
     */
    fun retentionMillis(): Long {
        return MobaConfigModule.replayRetentionHours.hours.inWholeMilliseconds
    }

    /*
     功能：将稀疏非空指令帧列表经 Protobuf 序列化 + GZIP 压缩为紧凑字节数组。
     */
    fun compressSparseFrames(frames: List<MobaFrameData>): ByteArray {
        val bundleBytes = MobaReplayFramesBundle.newBuilder()
            .addAllFrames(frames)
            .build()
            .toByteArray()
        val outputStream = ByteArrayOutputStream()
        GZIPOutputStream(outputStream).use { gzipStream ->
            gzipStream.write(bundleBytes)
        }
        return outputStream.toByteArray()
    }

    /*
     功能：将 GZIP 压缩后的字节数组解压还原为稀疏非空指令帧列表。
     */
    fun decompressSparseFrames(payload: ByteArray): List<MobaFrameData> {
        if (payload.isEmpty()) {
            return emptyList()
        }
        val rawBytes = GZIPInputStream(ByteArrayInputStream(payload)).use { gzipStream ->
            gzipStream.readBytes()
        }
        return MobaReplayFramesBundle.parseFrom(rawBytes).framesList
    }

    /*
     功能：写入英雄峡谷终局压缩回放文档。
     */
    suspend fun archiveFinishedGame(dbMobaReplay: DbMobaReplay) {
        Db.dbMobaReplay.insert(dbMobaReplay)
    }

    /*
     功能：查询本人最近 72 逻辑小时内英雄峡谷对局摘要，投影排除稀疏帧压缩字节数组。
     */
    suspend fun listForPlayer(playerId: Long): List<DbMobaReplay> {
        return Db.dbMobaReplay.findSorted(
            Filters.and(participantFilter(playerId), unexpiredFilter()),
            Sorts.descending(DbMobaReplay::finishedAt.name, "_id"),
            Projections.exclude(DbMobaReplay::sparseFramesPayload.name),
        )
    }

    /*
     功能：同时按回放 ID、参与者身份与逻辑时间校验查询单局完整回放。
     */
    suspend fun findForPlayer(playerId: Long, replayId: Long): DbMobaReplay? {
        return Db.dbMobaReplay.findFirst(
            Filters.and(Filters.eq("_id", replayId), participantFilter(playerId), unexpiredFilter()),
        )
    }

    /*
     功能：永久删除截至指定逻辑时间已满保留期限的英雄峡谷回放文档。
     */
    suspend fun deleteExpiredAt(logicalTimeMillis: Long) {
        Db.dbMobaReplay.deleteMany(
            Filters.lte(DbMobaReplay::finishedAt.name, Date(logicalTimeMillis - retentionMillis())),
        )
    }

    private fun participantFilter(playerId: Long) = Filters.eq(DbMobaReplay::humanPlayerIds.name, playerId)

    private fun unexpiredFilter() =
        Filters.gt(DbMobaReplay::finishedAt.name, Date(GameClock.nowMillis() - retentionMillis()))
}
