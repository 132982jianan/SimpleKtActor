package game.game.modules.event.model

import game.game.modules.player.actor.PlayerActor
import game.common.modules.event.model.IEventData
import game.game.modules.player.model.Player

/** 玩家分钟级心跳事件：由客户端心跳在 PlayerActor 邮箱内按分钟节流发布，供活动等模块巡检。 */
data class PlayerMinuteHeartbeatEventData(
    val player: Player,
    val nowMillis: Long,
) : IEventData
