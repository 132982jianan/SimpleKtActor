package game.insight.modules.mail.model

import kotlinx.serialization.Serializable

/**
 * 有效全服邮件模板列表响应体。
 */
@Serializable
data class GlobalMailListResponse(
    val mails: List<GlobalMailViewResponse>,
)
