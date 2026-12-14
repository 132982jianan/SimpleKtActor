package game.insight.modules.mail.model

import kotlinx.serialization.Serializable

/**
 * 运维发邮件统一道具附件载荷（itemId: 1=欢乐豆 2=捕鱼子弹 10001+=背包实体道具）。
 */
@Serializable
data class MailRewardPayload(
    val itemId: Int,
    val count: Long,
)
