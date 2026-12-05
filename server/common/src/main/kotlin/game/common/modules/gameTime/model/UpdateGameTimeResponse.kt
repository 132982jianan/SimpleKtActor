package game.common.modules.gameTime.model

import kotlinx.serialization.Serializable

/*
 功能：集群分布式时间调整总结果数据模型。
 */
@Serializable
data class UpdateGameTimeResponse(
    val success: Boolean,
    val message: String,
    val systemTimeMillis: Long,
    val gameTimeMillis: Long,
    val offsetMillis: Long,
    val dayKey: String,
    val nodes: List<NodeTimeSyncResult>,
)
