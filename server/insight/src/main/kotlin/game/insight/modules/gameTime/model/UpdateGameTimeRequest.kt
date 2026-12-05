package game.insight.modules.gameTime.model

import kotlinx.serialization.Serializable

/*
 功能：Insight 调整分布式时间请求数据模型（operation: SET | ADD_HOURS | NEXT_DAY | NEXT_WEEK | RESET）。
 */
@Serializable
data class UpdateGameTimeRequest(
    val operation: String,
    val targetTimeMillis: Long? = null,
    val deltaHours: Long? = null,
)
