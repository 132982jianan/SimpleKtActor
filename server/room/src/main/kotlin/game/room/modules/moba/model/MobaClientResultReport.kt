package game.room.modules.moba.model

import game.proto.MobaEndReason
import game.proto.MobaPlayerBattleStats

/**
 * 客户端上报的终局战果快照（用于多端多数票共识裁决）。
 */
data class MobaClientResultReport(
    val playerId: Long,
    val winnerTeam: Int,
    val endFrame: Int,
    val endReason: MobaEndReason,
    val finalStateHash: Int,
    val statsList: List<MobaPlayerBattleStats>,
    val reportedAtMs: Long,
)
