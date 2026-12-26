package game.game.modules.event.model

import game.common.modules.event.model.IEventData
import game.game.modules.player.actor.PlayerActorState
import kotlinx.datetime.LocalDate

/** 各模块在玩家邮箱内依次查询自己的数据，并独立推送给当前会话。 */
data class PlayerSyncModuleDataEventData(
    val playerActorState: PlayerActorState,
    val login: Boolean,
    val day: LocalDate,
) : IEventData
