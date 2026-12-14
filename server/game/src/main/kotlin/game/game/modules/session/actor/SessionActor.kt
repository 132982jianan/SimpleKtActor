package game.game.modules.session.actor

import game.common.actor.Actor

/*
 功能：单条客户端 WebSocket 连接会话 Actor 类型别名，串行处理握手、心跳与消息收发。
 */
typealias SessionActor = Actor<SessionActorId, SessionActorState>
