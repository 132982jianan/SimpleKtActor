package game.game.modules.event.model

import game.common.modules.event.model.IEventData
import game.game.modules.player.actor.PlayerActorState

/*
 功能：玩家业务事件基类契约，供任务等系统统一订阅与转换事件。
 */
interface IPlayerEventData : IEventData {
    val playerActorState: PlayerActorState?
    val eventTimeMillis: Long
}
