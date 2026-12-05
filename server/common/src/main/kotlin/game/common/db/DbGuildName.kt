package game.common.db

import game.common.mongo.DbDocument
import kotlinx.serialization.Serializable

/**
 * 公会名称全局唯一索引文档（集合名：GuildName，_id 为规范化后的公会名）。
 */
@Serializable
data class DbGuildName(
    override val _id: String,
    val guildId: Long,
) : DbDocument<String>
