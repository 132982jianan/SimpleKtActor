package game.common.modules.gomoku

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Projections
import com.mongodb.client.model.Sorts
import game.common.db.DbGomokuReplay
import game.common.mongo.Db
import game.common.service.IService
import game.common.time.GameClock
import java.util.Date
import kotlin.time.Duration.Companion.hours

/*
 功能：管理已结束五子棋对局的 MongoDB 棋谱，统一处理参与者查询和逻辑时间过期规则。
 */
object GomokuReplayArchiveService : IService {
    val retention = 72.hours

    /*
     功能：写入终局棋谱，同一个 replayId 重试时保留已保存的记录。
     */
    suspend fun archiveFinishedGame(dbGomokuReplay: DbGomokuReplay) {
        Db.dbGomokuReplay.insert(dbGomokuReplay)
    }

    /*
     功能：仅查询本人未过期五子棋对局的摘要字段，列表不加载动作序列。
     */
    suspend fun listForPlayer(playerId: Long): List<DbGomokuReplay> =
        Db.dbGomokuReplay.findSorted(
            // 1. 过滤本人参与且未超过保留期的对局记录
            Filters.and(participantFilter(playerId), unexpiredFilter()),
            // 2. 按结束时间与主键降序排列
            Sorts.descending(DbGomokuReplay::endedAt.name, "_id"),
            // 3. 排除动作明细序列，仅返回列表摘要字段
            Projections.exclude(DbGomokuReplay::actions.name),
        )

    /*
     功能：同时按棋谱 ID、玩家身份和逻辑时间读取一份完整五子棋棋谱。
     */
    suspend fun findForPlayer(playerId: Long, replayId: Long): DbGomokuReplay? =
        Db.dbGomokuReplay.findFirst(
            Filters.and(Filters.eq("_id", replayId), participantFilter(playerId), unexpiredFilter()),
        )

    /*
     功能：永久删除截至指定逻辑时间已经满 72 小时的五子棋棋谱。
     */
    suspend fun deleteExpiredAt(logicalTimeMillis: Long) {
        Db.dbGomokuReplay.deleteMany(
            Filters.lte(DbGomokuReplay::endedAt.name, Date(logicalTimeMillis - retention.inWholeMilliseconds)),
        )
    }

    private fun participantFilter(playerId: Long) = Filters.eq("players.playerId", playerId)

    private fun unexpiredFilter() =
        Filters.gt(DbGomokuReplay::endedAt.name, Date(GameClock.nowMillis() - retention.inWholeMilliseconds))
}
