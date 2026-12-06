package game.common.db.model

import kotlinx.serialization.Serializable

/**
 * 五子棋棋谱参与者终局快照。
 */
@Serializable
data class GomokuReplayParticipant(val playerId: Long, val nickname: String, val color: Int)
