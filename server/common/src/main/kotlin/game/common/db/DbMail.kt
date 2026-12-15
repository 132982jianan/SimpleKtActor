package game.common.db

import game.common.db.model.MailRewardEntry
import game.common.mongo.DbDocument
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/**
 * 个人邮件独立集合文档（集合名：Mail），由 Center.MailActor(playerId) 独占串行修改。
 */
@Serializable
data class DbMail(
    override val _id: Long,
    val playerId: Long,
    val globalMailId: Long = 0L,
    val templateKey: String = "",
    val title: String,
    val content: String,
    val flag: Int = 0,
    val rewards: List<MailRewardEntry> = emptyList(),
    val mailCategory: Int = 0,
    val extraJson: String = "",
    @Contextual val createdAt: Instant,
    @Contextual val expireAt: Instant,
    @Contextual val claimedAt: Instant? = null,
) : DbDocument<Long> {
    companion object {
        const val FLAG_READ = 1 shl 0
        const val FLAG_CLAIMED = 1 shl 1
        const val FLAG_LOCKED = 1 shl 2
        const val FLAG_MARKED = 1 shl 3
        const val FLAG_SHOW_ONLY = 1 shl 4
    }

    val isRead: Boolean
        get() = (flag and FLAG_READ) != 0

    val isClaimed: Boolean
        get() = (flag and FLAG_CLAIMED) != 0

    val isLocked: Boolean
        get() = (flag and FLAG_LOCKED) != 0

    val isMarked: Boolean
        get() = (flag and FLAG_MARKED) != 0

    val isShowOnly: Boolean
        get() = (flag and FLAG_SHOW_ONLY) != 0

    val hasClaimableReward: Boolean
        get() = rewards.isNotEmpty() && !isShowOnly && !isClaimed
}
