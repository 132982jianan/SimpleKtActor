package game.insight.modules.slg.model

import kotlinx.serialization.Serializable

/**
 * 运维调整跨服 KvK 赛季阶段响应。
 */
@Serializable
data class SlgKvkPhaseResponse(
    val ok: Boolean,
    val currentPhase: Int,
    val seasonId: Int,
    val message: String,
)
