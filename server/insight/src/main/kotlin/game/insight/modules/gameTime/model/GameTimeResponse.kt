package game.insight.modules.gameTime.model

import kotlinx.serialization.Serializable

/*
 功能：Insight 查询集群当前分布式时间状态数据模型。
 */
@Serializable
data class GameTimeResponse(
    val systemTimeMillis: Long,
    val gameTimeMillis: Long,
    val offsetMillis: Long,
    val dayKey: String,
    val timezone: String = "Asia/Shanghai",
)
