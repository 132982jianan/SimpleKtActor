package game.common.db

import game.common.db.model.DdzRecordedAction
import game.common.db.model.DdzReplayInitialHand
import game.common.db.model.DdzReplayParticipant
import game.common.mongo.DbDocument
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/**
 * 斗地主终局明牌回放持久化文档（集合名：DdzReplay），72 逻辑小时后过期。
 * 列表投影查询不加载 initialHands、bottomCards 与 actions。
 */
@Serializable
data class DbDdzReplay(
    override val _id: Long,
    val tierId: Int,
    val tierName: String,
    val baseScore: Long,
    @Contextual val endedAt: Instant,
    val landlordSeat: Int,
    val landlordWon: Boolean,
    val finalMultiplier: Int,
    val springType: Int,
    val firstBidSeat: Int,
    val players: List<DdzReplayParticipant>,
    val initialHands: List<DdzReplayInitialHand> = emptyList(),
    val bottomCards: List<Int> = emptyList(),
    val actions: List<DdzRecordedAction> = emptyList(),
) : DbDocument<Long>
