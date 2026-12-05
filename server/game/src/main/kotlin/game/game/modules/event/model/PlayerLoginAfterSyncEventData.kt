package game.game.modules.event.model

import game.common.modules.event.model.IEventData
import game.game.modules.player.model.Player

data class PlayerLoginAfterSyncEventData(val player: Player, val login: Boolean) : IEventData
