package game.common.modules.mail

import com.mongodb.client.model.Filters
import game.common.db.DbGlobalMail
import game.common.db.DbMail
import game.common.mongo.Db
import game.common.rpc.Cluster
import game.common.service.IService
import game.rpc.proto.CenterMailCleanExpiredAsk
import java.util.Date

/*
 功能：邮件持久化过期清理公共服务，支持定期清理与 GM 重置逻辑时钟前防复活强清理。
 */
object MailArchiveService : IService {
    /*
     功能：永久删除截至指定逻辑时间戳已过期的全部个人邮件与全服邮件模板，并通知 Center 刷新内存缓存。
     */
    suspend fun deleteExpiredAt(logicalTimeMillis: Long): Pair<Long, Long> {
        val cutoffDate = Date(logicalTimeMillis)
        val deletedPersonal = Db.dbMail.deleteMany(Filters.lte(DbMail::expireAt.name, cutoffDate))
        val deletedGlobal = Db.dbGlobalMail.deleteMany(Filters.lte(DbGlobalMail::expireAt.name, cutoffDate))
        Cluster.callCenter { stub ->
            stub.mailCleanExpired(
                CenterMailCleanExpiredAsk.newBuilder()
                    .setCutoffMillis(logicalTimeMillis)
                    .build(),
            )
        }
        return deletedPersonal to deletedGlobal
    }
}
