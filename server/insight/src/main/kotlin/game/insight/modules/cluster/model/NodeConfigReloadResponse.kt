package game.insight.modules.cluster.model

import kotlinx.serialization.Serializable

/*
 功能：单节点配置热重载结果数据模型。
 */
@Serializable
data class NodeConfigReloadResponse(
    val nodeKind: String,
    val nodeId: Int,
    val ok: Boolean,
    val message: String,
)
