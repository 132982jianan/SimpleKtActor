package game.insight.modules.slg.model

import kotlinx.serialization.Serializable

/**
 * SLG 全集群地图负载与 KvK 当前赛季阶段总览响应。
 */
@Serializable
data class SlgClusterStatusResponse(
    val seasonId: Int,
    val kvkPhase: Int,
    val kvkMapId: Int,
    val maps: List<SlgMapNodeStatsResponse>,
)
