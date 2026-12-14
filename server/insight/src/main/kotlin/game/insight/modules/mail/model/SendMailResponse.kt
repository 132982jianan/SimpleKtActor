package game.insight.modules.mail.model

import kotlinx.serialization.Serializable

/**
 * 运维邮件发送与撤回通用响应体。
 */
@Serializable
data class SendMailResponse(
    val ok: Boolean,
    val message: String,
    val sentCount: Int = 0,
    val globalMailId: Long = 0L,
)
