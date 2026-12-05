package game.common.db.model.activity

import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/** 单个已开启活动实例的基础时间元数据。 */
@Serializable
data class ActivityBasic(
    val activityId: Int,
    @Contextual val openAt: Instant,
    @Contextual val closeAt: Instant? = null,
)
