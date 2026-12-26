package game.game.modules.event.model

import game.common.modules.event.model.IEventData
import game.game.modules.player.actor.PlayerActorState
import kotlinx.datetime.LocalDate

/** 登录或日期变化的初始化阶段。GM 回拨也会刷新，但不会触发向前跨日的业务。 */
data class PlayerLoginEventData(
    val playerActorState: PlayerActorState,
    val newDay: Boolean,
    val now: Long,
    val day: LocalDate,
    val login: Boolean,
) : IEventData
