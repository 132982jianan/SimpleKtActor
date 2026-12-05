package game.common.modules.mj

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Projections
import com.mongodb.client.model.Sorts
import game.common.db.DbMjReplay
import game.common.mongo.Db
import game.common.service.IService
import game.common.time.GameClock
import java.util.Date
import kotlin.time.Duration.Companion.hours

/*
 功能：管理已结束经典大众麻将对局的 MongoDB 明牌回放，统一处理参与者查询和 72 逻辑小时过期清理。
 */
object MjReplayArchiveService : IService {
    val retention = 72.hours

    /*
     功能：写入麻将终局回放文档。
     */
    suspend fun archiveFinishedGame(dbMjReplay: DbMjReplay) {
        Db.dbMjReplay.insert(dbMjReplay)
    }

    /*
     功能：查询本人最近 72 逻辑小时内麻将对局摘要，投影排除初始手牌与动作步骤数组。
     */
    suspend fun listForPlayer(playerId: Long): List<DbMjReplay> {
        return Db.dbMjReplay.findSorted(
            Filters.and(participantFilter(playerId), unexpiredFilter()),
            Sorts.descending(DbMjReplay::endedAt.name, "_id"),
            Projections.exclude(
                DbMjReplay::initialHands.name,
                DbMjReplay::actions.name,
            ),
        )
    }

    /*
     功能：同时按回放 ID、参与者身份与逻辑时间查询单局完整麻将回放。
     */
    suspend fun findForPlayer(playerId: Long, replayId: Long): DbMjReplay? {
        return Db.dbMjReplay.findFirst(
            Filters.and(Filters.eq("_id", replayId), participantFilter(playerId), unexpiredFilter()),
        )
    }

    /*
     功能：永久删除截至指定逻辑时间已满 72 小时的麻将回放。
     */
    suspend fun deleteExpiredAt(logicalTimeMillis: Long) {
        Db.dbMjReplay.deleteMany(
            Filters.lte(DbMjReplay::endedAt.name, Date(logicalTimeMillis - retention.inWholeMilliseconds)),
        )
    }

    private fun participantFilter(playerId: Long) = Filters.eq("players.playerId", playerId)

    private fun unexpiredFilter() =
        Filters.gt(DbMjReplay::endedAt.name, Date(GameClock.nowMillis() - retention.inWholeMilliseconds))
}
