package game.common.modules.gameTime.model

import kotlinx.serialization.Serializable

/*
 功能：单个节点同步分布式时间偏移的结果明细数据模型。
 */
@Serializable
data class NodeTimeSyncResult(
    val nodeKind: String,
    val nodeId: Int,
    val reachable: Boolean,
    val applied: Boolean,
    val currentOffsetMillis: Long,
    val currentGameTimeMillis: Long,
    val message: String,
)
