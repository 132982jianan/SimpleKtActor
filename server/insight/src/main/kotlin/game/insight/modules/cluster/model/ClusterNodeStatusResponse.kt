package game.insight.modules.cluster.model

import kotlinx.serialization.Serializable

/*
 功能：Insight 展示的单个集群节点实时运行状态数据模型。
 */
@Serializable
data class ClusterNodeStatusResponse(
    val nodeKind: String,
    val nodeId: Int,
    val processName: String,
    val privateIp: String,
    val privateRpcPort: Int,
    val publicIp: String,
    val publicPort: Int,
    val reachable: Boolean,
    val startInstant: Long,
    val systemTimeMillis: Long,
    val gameTimeMillis: Long,
    val offsetMillis: Long,
    val usedMemoryMb: Long,
    val maxMemoryMb: Long,
    val availableProcessors: Int,
    val error: String = "",
)
