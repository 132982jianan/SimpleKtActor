package game.insight.modules.mail.model

import kotlinx.serialization.Serializable

/**
 * 定向向指定玩家发送邮件请求体。
 */
@Serializable
data class SendPlayerMailRequest(
    val targetPlayerIds: List<Long>,
    val templateKey: String = "gm_custom",
    val title: String = "",
    val content: String = "",
    val rewards: List<MailRewardPayload> = emptyList(),
    val expireDays: Int = 30,
    val showOnly: Boolean = false,
)
