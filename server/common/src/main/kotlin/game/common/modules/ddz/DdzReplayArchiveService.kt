package game.common.modules.ddz

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Projections
import com.mongodb.client.model.Sorts
import game.common.db.DbDdzReplay
import game.common.mongo.Db
import game.common.service.IService
import game.common.time.GameClock
import java.util.Date
import kotlin.time.Duration.Companion.hours

/*
 功能：管理已结束斗地主对局的 MongoDB 明牌回放，统一处理参与者查询和 72 逻辑小时过期清理。
 */
object DdzReplayArchiveService : IService {
    val retention = 72.hours

    /*
     功能：写入斗地主终局回放文档。
     */
    suspend fun archiveFinishedGame(dbDdzReplay: DbDdzReplay) {
        Db.dbDdzReplay.insert(dbDdzReplay)
    }

    /*
     功能：查询本人最近 72 逻辑小时内斗地主对局摘要，投影排除手牌与步骤数组。
     */
    suspend fun listForPlayer(playerId: Long): List<DbDdzReplay> {
        return Db.dbDdzReplay.findSorted(
            Filters.and(participantFilter(playerId), unexpiredFilter()),
            Sorts.descending(DbDdzReplay::endedAt.name, "_id"),
            Projections.exclude(
                DbDdzReplay::initialHands.name,
                DbDdzReplay::bottomCards.name,
                DbDdzReplay::actions.name,
            ),
        )
    }

    /*
     功能：同时按回放 ID、参与者身份与逻辑时间查询单局完整斗地主回放。
     */
    suspend fun findForPlayer(playerId: Long, replayId: Long): DbDdzReplay? {
        return Db.dbDdzReplay.findFirst(
            Filters.and(Filters.eq("_id", replayId), participantFilter(playerId), unexpiredFilter()),
        )
    }

    /*
     功能：永久删除截至指定逻辑时间已满 72 小时的斗地主回放。
     */
    suspend fun deleteExpiredAt(logicalTimeMillis: Long) {
        Db.dbDdzReplay.deleteMany(
            Filters.lte(DbDdzReplay::endedAt.name, Date(logicalTimeMillis - retention.inWholeMilliseconds)),
        )
    }

    private fun participantFilter(playerId: Long) = Filters.eq("players.playerId", playerId)

    private fun unexpiredFilter() =
        Filters.gt(DbDdzReplay::endedAt.name, Date(GameClock.nowMillis() - retention.inWholeMilliseconds))
}
