package game.common.db

import kotlin.time.Instant
import kotlinx.serialization.Contextual
import game.common.mongo.DbDocument
import kotlinx.serialization.Serializable

/**
 * 账号持久化文档（集合名：Account），用于 Game 跨服原子占位与互踢。
 * 限定 1 个账号全服最多 1 个角色：sectorId=0 表示尚未首次选服建角，建角或迁服后记录该角色当前所属区服 ID。
 */
@Serializable
data class DbAccount(
    override val _id: String,
    val loginName: String,
    val gameId: Int? = null,
    @Contextual val loginInstant: Instant? = null,
    val playerId: Long,
    val sectorId: Int = 0,
    @Contextual val createdAt: Instant,
) : DbDocument<String>
