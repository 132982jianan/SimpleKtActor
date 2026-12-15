package game.insight.modules.slg.model

import kotlinx.serialization.Serializable

/**
 * 单个 SLG 大地图节点负载快照。
 */
@Serializable
data class SlgMapNodeStatsResponse(
    val slgNodeId: Int,
    val mapId: Int,
    val cityCount: Int,
    val troopCount: Int,
    val battleCount: Int,
    val rallyCount: Int,
    val watcherCount: Int,
    val message: String,
)
