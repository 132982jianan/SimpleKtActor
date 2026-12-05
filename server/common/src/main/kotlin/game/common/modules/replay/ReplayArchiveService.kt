package game.common.modules.replay

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Projections
import com.mongodb.client.model.Sorts
import game.common.db.DbReplay
import game.common.mongo.Db
import game.common.service.IService
import game.common.time.GameClock
import java.util.Date
import kotlin.time.Duration.Companion.hours

/*
 功能：管理已结束对局的 MongoDB 棋谱，统一处理参与者查询和逻辑时间过期规则。
 */
object ReplayArchiveService : IService {
    val retention = 72.hours

    /*
     功能：写入终局棋谱，同一个 replayId 重试时保留已保存的记录。
     */
    suspend fun archiveFinishedGame(dbReplay: DbReplay) {
        Db.dbReplay.insert(dbReplay)
    }

    /*
     功能：仅查询本人未过期对局的摘要字段，列表不加载动作序列。
     */
    suspend fun listForPlayer(playerId: Long): List<DbReplay> =
        Db.dbReplay.findSorted(
            Filters.and(participantFilter(playerId), unexpiredFilter()),
            Sorts.descending(DbReplay::endedAt.name, "_id"), Projections.exclude(DbReplay::actions.name),
        )

    /*
     功能：同时按棋谱 ID、玩家身份和逻辑时间读取一份完整棋谱。
     */
    suspend fun findForPlayer(playerId: Long, replayId: Long): DbReplay? =
        Db.dbReplay.findFirst(Filters.and(Filters.eq("_id", replayId), participantFilter(playerId), unexpiredFilter()))

    /*
     功能：永久删除截至指定逻辑时间已经满 72 小时的棋谱。
     */
    suspend fun deleteExpiredAt(logicalTimeMillis: Long) {
        Db.dbReplay.deleteMany(Filters.lte(DbReplay::endedAt.name, Date(logicalTimeMillis - retention.inWholeMilliseconds)))
    }

    private fun participantFilter(playerId: Long) = Filters.eq("players.playerId", playerId)

    private fun unexpiredFilter() =
        Filters.gt(DbReplay::endedAt.name, Date(GameClock.nowMillis() - retention.inWholeMilliseconds))
}
