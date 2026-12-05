package game.common.mongo

import game.common.db.DbGlobal
import game.common.time.GameClock
import kotlin.time.Instant

/** 加载数据库分区码与首次开服时间。所有使用同一数据库的节点共用首次持久化的值。 */
object GlobalDb {
    var code: Int = 0
        private set

    var firstOpenAt: Instant? = null
        private set

    suspend fun load() {
        val globalDoc = Db.dbGlobal.findOne(DbGlobal.ID)
        code = globalDoc?.code ?: initCode()
        firstOpenAt = globalDoc?.firstOpenAt ?: initFirstOpenAt()
    }

    private suspend fun initCode(): Int {
        val newCode = GameClock.nowZoned().dayOfMonth
        return if (Db.dbGlobal.setOnce(DbGlobal.ID, DbGlobal::code, newCode)) {
            newCode
        } else {
            checkNotNull(Db.dbGlobal.findOne(DbGlobal.ID)).code
        }
    }

    private suspend fun initFirstOpenAt(): Instant {
        val nowInstant = GameClock.now()
        return if (Db.dbGlobal.setOnce(DbGlobal.ID, DbGlobal::firstOpenAt, nowInstant)) {
            nowInstant
        } else {
            checkNotNull(Db.dbGlobal.findOne(DbGlobal.ID)?.firstOpenAt)
        }
    }
}
