package game.game.modules.event.model

import game.game.modules.player.actor.PlayerActorState

/**
 * 5v5 英雄峡谷终局单场击杀/助攻/推塔计数事件（用于驱动 moba_kill_assist_num 与 moba_tower_destroy_num 任务）。
 */
data class PlayerMobaStatsEventData(
    override val playerActorState: PlayerActorState?,
    val killAssistCount: Int,
    val towersDestroyed: Int,
    val happenedAtMillis: Long,
) : IPlayerEventData {
    override val eventTimeMillis: Long
        get() = happenedAtMillis
}
