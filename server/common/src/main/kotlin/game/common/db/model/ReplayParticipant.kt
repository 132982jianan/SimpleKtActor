package game.common.db.model

import kotlinx.serialization.Serializable

@Serializable
data class ReplayParticipant(val playerId: Long, val nickname: String, val color: Int)
