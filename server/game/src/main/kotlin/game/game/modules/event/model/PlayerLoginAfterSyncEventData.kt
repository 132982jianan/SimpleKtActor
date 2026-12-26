package game.game.modules.event.model

import game.common.modules.event.model.IEventData
import game.game.modules.player.actor.PlayerActorState

data class PlayerLoginAfterSyncEventData(
    val playerActorState: PlayerActorState,
    val login: Boolean,
) : IEventData
