package game.common.db.model.activity

import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/** 玩家活动模块总存档：直接内嵌于 DbPlayer，记录互斥组、已生效控制策略及活跃活动实例。 */
@Serializable
data class PlayerActivityData(
    val mutualEndMap: Map<Int, @Contextual Instant> = emptyMap(),
    val openControlMap: Map<Int, @Contextual Instant> = emptyMap(),
    val openActivityMap: Map<Int, BaseActivityData> = emptyMap(),
)
