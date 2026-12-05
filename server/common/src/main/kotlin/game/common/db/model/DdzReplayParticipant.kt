package game.common.db.model

import kotlinx.serialization.Serializable

/**
 * 斗地主终局回放单家参与者结算记录。
 */
@Serializable
data class DdzReplayParticipant(
    val seat: Int,
    val playerId: Long,
    val nickname: String,
    val isLandlord: Boolean,
    val beansDelta: Long,
    val scoreDelta: Int,
)
