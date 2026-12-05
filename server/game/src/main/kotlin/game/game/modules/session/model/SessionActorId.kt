package game.game.modules.session.model

import game.common.actor.ActorIdBase

/*
 功能：SessionActor 唯一标识数据模型（每个 WebSocket 连接对应一个 SessionActorId）。
 */
data class SessionActorId(
    val sessionId: Long,
) : ActorIdBase
