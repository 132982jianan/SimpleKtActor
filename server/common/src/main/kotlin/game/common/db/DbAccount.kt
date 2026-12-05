package game.common.db

import kotlin.time.Instant
import kotlinx.serialization.Contextual
import game.common.mongo.DbDocument
import kotlinx.serialization.Serializable

/**
 * 账号持久化文档（集合名：Account），用于 Game 跨服原子占位与互踢。
 */
@Serializable
data class DbAccount(
    override val _id: String,
    val loginName: String,
    val gameId: Int? = null,
    @Contextual val loginInstant: Instant? = null,
    val playerId: Long,
    @Contextual val createdAt: Instant,
) : DbDocument<String>
