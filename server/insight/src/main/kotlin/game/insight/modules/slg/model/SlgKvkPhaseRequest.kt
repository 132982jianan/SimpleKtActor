package game.insight.modules.slg.model

import kotlinx.serialization.Serializable

/**
 * 运维手动推进或重置跨服 KvK 赛季阶段请求。
 */
@Serializable
data class SlgKvkPhaseRequest(
    val targetPhase: Int,
    val resetSeason: Boolean = false,
)
