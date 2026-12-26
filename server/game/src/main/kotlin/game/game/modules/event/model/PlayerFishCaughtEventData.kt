package game.game.modules.event.model

import game.game.modules.player.actor.PlayerActorState

/**
 * 玩家在多人在线捕鱼中捕获鱼/击杀 Boss 事件，驱动日常/周常捕鱼任务进度（支持在线与离线复用）。
 */
data class PlayerFishCaughtEventData(
    override val playerActorState: PlayerActorState?,
    val caughtCount: Int,
    val bossCaughtCount: Int,
    val earnedBeans: Long,
    val happenedAtMillis: Long,
) : IPlayerEventData {
    override val eventTimeMillis: Long
        get() = happenedAtMillis
}
