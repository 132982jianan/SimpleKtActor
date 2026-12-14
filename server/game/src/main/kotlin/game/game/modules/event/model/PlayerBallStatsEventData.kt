package game.game.modules.event.model

import game.game.modules.player.model.Player

/*
 功能：球球大作战单局战绩任务事件（驱动吞噬击杀数与进入前三名次数任务）。
 */
data class PlayerBallStatsEventData(
    override val player: Player?,
    val killCount: Int,
    val top3Count: Int,
    override val eventTimeMillis: Long,
) : IPlayerEventData
