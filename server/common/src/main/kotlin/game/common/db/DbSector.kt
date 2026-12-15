package game.common.db

import game.common.mongo.DbDocument
import game.common.time.GameClock
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/**
 * 多区服配置与战区归属持久化文档（集合名：Sector），参考 slm DbSector。
 * 默认起服自动幂等初始化至少 3 个区服（荣耀一服 / 苍穹二服 / 星辰三服），同属 crossBlockId=1 支撑跨服玩法。
 */
@Serializable
data class DbSector(
    override val _id: Int,
    val sectorName: String,
    val crossBlockId: Int = 1,
    val state: Int = 1,
    @Contextual val firstOpenAt: Instant = GameClock.now(),
    val isNew: Boolean = true,
    val isRecommend: Boolean = false,
    val registerLimit: Int = 50000,
    val registeredCount: Int = 0,
    val allowMigrateIn: Boolean = true,
) : DbDocument<Int>
