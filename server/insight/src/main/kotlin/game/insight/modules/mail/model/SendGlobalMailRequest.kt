package game.insight.modules.mail.model

import kotlinx.serialization.Serializable

/**
 * 发布全服邮件模板请求体。
 */
@Serializable
data class SendGlobalMailRequest(
    val title: String,
    val content: String,
    val rewards: List<MailRewardPayload> = emptyList(),
    val expireDays: Int = 30,
    val minPlayerCreatedAtMs: Long = 0L,
    val maxPlayerCreatedAtMs: Long = 0L,
    val operator: String = "insight_gm",
)
