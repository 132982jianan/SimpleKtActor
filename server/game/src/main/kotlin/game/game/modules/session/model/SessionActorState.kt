package game.game.modules.session.model

import game.common.actor.ActorStateBase
import io.netty.channel.Channel

/*
 功能：SessionActor 运行时状态数据模型，维护底层 Netty Channel 及登录后的账号与 Game 绑定关系。
 */
data class SessionActorState(
    val channel: Channel,
    var accountId: String? = null,
    var playerId: Long? = null,
    var kicked: Boolean = false,
) : ActorStateBase<SessionActorId>
