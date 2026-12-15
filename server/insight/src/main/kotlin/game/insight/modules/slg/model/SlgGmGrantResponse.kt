package game.insight.modules.slg.model

import kotlinx.serialization.Serializable

/**
 * 运维发放 SLG 道具响应。
 */
@Serializable
data class SlgGmGrantResponse(
    val ok: Boolean,
    val message: String,
)
