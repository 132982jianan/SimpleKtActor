package game.common.db.model

import game.proto.MailRewardItem
import kotlinx.serialization.Serializable

/**
 * 邮件附件条目的 BSON 内嵌模型（全大厅统一大道具 ID：1=欢乐豆 2=捕鱼子弹 10001+=背包实体道具）。
 */
@Serializable
data class MailRewardEntry(
    val itemId: Int,
    val count: Long = 0L,
) {
    fun toProto(): MailRewardItem {
        return MailRewardItem.newBuilder()
            .setItemId(itemId)
            .setCount(count)
            .build()
    }

    companion object {
        fun fromProto(item: MailRewardItem): MailRewardEntry {
            return MailRewardEntry(
                itemId = item.itemId,
                count = item.count,
            )
        }
    }
}
