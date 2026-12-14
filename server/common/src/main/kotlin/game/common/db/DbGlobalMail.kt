package game.common.db

import game.common.db.model.MailRewardEntry
import game.common.mongo.DbDocument
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/**
 * 全服邮件模板池独立集合文档（集合名：GlobalMail），由 Center.MailManagerActor 串行维护，玩家按游标增量合并。
 */
@Serializable
data class DbGlobalMail(
    override val _id: Long,
    val title: String,
    val content: String,
    val rewards: List<MailRewardEntry> = emptyList(),
    @Contextual val minPlayerCreatedAt: Instant? = null,
    @Contextual val maxPlayerCreatedAt: Instant? = null,
    @Contextual val createdAt: Instant,
    @Contextual val expireAt: Instant,
    val operator: String = "system",
) : DbDocument<Long>
