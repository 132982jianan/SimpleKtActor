package game.game.modules.event.model

import game.common.modules.event.model.IEventData
import game.game.modules.player.actor.PlayerActorState

/** 玩家分钟级心跳事件：由客户端心跳在 PlayerActor 邮箱内按分钟节流发布，供活动等模块巡检。 */
data class PlayerMinuteHeartbeatEventData(
    val playerActorState: PlayerActorState,
    val nowMillis: Long,
) : IEventData
