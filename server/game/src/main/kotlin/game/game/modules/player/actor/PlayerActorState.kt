package game.game.modules.player.actor

import game.common.actor.ActorStateBase
import game.game.modules.player.model.Player

/*
 功能：PlayerActor 运行时状态封装，持有在线玩家运行时对象 Player。
 */
data class PlayerActorState(
    val player: Player,
) : ActorStateBase<PlayerActorId>
