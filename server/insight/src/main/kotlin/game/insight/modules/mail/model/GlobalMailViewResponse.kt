package game.insight.modules.mail.model

import kotlinx.serialization.Serializable

/**
 * 单条有效全服邮件模板展示视图。
 */
@Serializable
data class GlobalMailViewResponse(
    val globalMailId: Long,
    val title: String,
    val content: String,
    val rewards: List<MailRewardPayload>,
    val createdAtMs: Long,
    val expireAtMs: Long,
    val operator: String,
)
