package game.room.modules.moba.model

/**
 * 单支队伍正在进行或冷却中的投降投票状态。
 */
data class MobaSurrenderVoteState(
    val team: Int,
    var active: Boolean = false,
    var initiatorPlayerId: Long = 0L,
    val playerId2AgreeMap: MutableMap<Long, Boolean> = LinkedHashMap(),
    var expireAtMs: Long = 0L,
    var cooldownUntilMs: Long = 0L,
)
