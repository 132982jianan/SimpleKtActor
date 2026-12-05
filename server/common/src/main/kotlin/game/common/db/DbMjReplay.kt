package game.common.db

import game.common.db.model.MjRecordedAction
import game.common.db.model.MjReplayInitialHand
import game.common.db.model.MjReplayParticipant
import game.common.mongo.DbDocument
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/**
 * 经典大众麻将终局明牌回放持久化文档（集合名：MjReplay），72 逻辑小时后过期。
 * 列表投影查询不加载 initialHands 与 actions。
 */
@Serializable
data class DbMjReplay(
    override val _id: Long,
    val tierId: Int,
    val tierName: String,
    val baseScore: Long,
    @Contextual val endedAt: Instant,
    val dealerSeat: Int,
    val endType: Int,
    val maxMultiplier: Int,
    val initialWallCount: Int,
    val players: List<MjReplayParticipant>,
    val initialHands: List<MjReplayInitialHand> = emptyList(),
    val actions: List<MjRecordedAction> = emptyList(),
) : DbDocument<Long>
