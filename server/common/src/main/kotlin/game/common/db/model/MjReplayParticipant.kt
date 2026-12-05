package game.common.db.model

import kotlinx.serialization.Serializable

/**
 * 经典麻将终局回放单家参与者结算记录。
 */
@Serializable
data class MjReplayParticipant(
    val seat: Int,
    val playerId: Long,
    val nickname: String,
    val isWinner: Boolean,
    val outcome: Int,
    val totalFan: Int,
    val finalMultiplier: Int,
    val beansDelta: Long,
    val scoreDelta: Int,
)
