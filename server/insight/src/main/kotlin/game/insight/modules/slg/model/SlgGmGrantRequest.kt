package game.insight.modules.slg.model

import kotlinx.serialization.Serializable

/**
 * 运维定向发放 SLG 道具/资源/迁服令请求。
 */
@Serializable
data class SlgGmGrantRequest(
    val playerId: Long,
    val items: Map<Int, Long>,
)
