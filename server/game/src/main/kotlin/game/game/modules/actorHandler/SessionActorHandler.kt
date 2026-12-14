package game.game.modules.actorHandler

import game.common.actor.Actor
import game.game.modules.account.actor.AccountActor
import game.game.modules.player.actor.PlayerActor
import game.game.modules.session.actor.SessionActor
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.game.modules.session.SessionService
import game.game.modules.session.actor.SessionActorId
import game.game.modules.session.actor.SessionActorState
import game.proto.LogoutReason
import game.rpc.proto.ActorAnswer
import game.rpc.proto.SessionClientMsgAsk
import game.rpc.proto.SessionConnectedAsk
import game.rpc.proto.SessionDisconnectedAsk
import game.rpc.proto.SessionKickAnswer
import game.rpc.proto.SessionKickAsk
import game.rpc.proto.SessionPushAnswer
import game.rpc.proto.SessionPushAsk
import game.rpc.proto.SessionShutdownAsk
import game.rpc.proto.SessionSyncGameTimeAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：SessionActor 的消息注册入口。
 */
class SessionActorHandler : IActorHandler {
    private val sessionService: SessionService
        get() = SingletonFactory.getInst(SessionService::class.java)

    private val logger = KotlinLogging.logger {}
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<SessionActorId, SessionActorState> {

            /*******************玩家请求*******************/

            //功能：（WebSocket 上行）按消息号分流：心跳在 Game 应答，账号登录在 Game 校验，其余已登录消息投递本机 AccountActor。
            protoRequest<SessionClientMsgAsk, ActorAnswer> { actor ->
                sessionService.dispatchSessionRequest(actor, this)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Game.GameClientHandler.channelActive -> Game.SessionActor）启动已绑定 Netty 连接的本地会话 Actor，并记录上线。
            protoSpawn<SessionConnectedAsk, ActorAnswer> { actor ->
                logger.debug { "SessionActor 上线: ${actor.actorId}" }
                ActorAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.DaemonRpcImpl.updateGameTime -> Game.SessionActor）在本会话邮箱内读取当前逻辑时间并推送客户端。
            protoRequest<SessionSyncGameTimeAsk, ActorAnswer> { actor ->
                sessionService.pushGameTime(actor.state)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.AccountActor 或 Game.PlayerActor -> Game.SessionActor）将指定消息号和消息体写到仍在线的客户端连接。
            protoRequest<SessionPushAsk, SessionPushAnswer> { actor ->
                sessionService.pushClientBytes(actor.state, this)
                SessionPushAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.AccountActor -> Game.SessionActor）向客户端推送登出原因，关闭连接并结束会话 Actor。
            protoRequest<SessionKickAsk, SessionKickAnswer> { actor ->
                sessionService.kickConnectedClient(actor, reason, message)
                SessionKickAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.GameClientHandler.channelInactive -> Game.SessionActor）结束本地会话；普通断连时通知本机 AccountActor 释放账号。
            protoRequest<SessionDisconnectedAsk, ActorAnswer> { actor ->
                sessionService.closeDisconnectedSession(actor)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.GameStart.stop -> Game.SessionActor）向客户端推送停服原因，关闭连接并结束会话 Actor。
            protoRequest<SessionShutdownAsk, ActorAnswer> { actor ->
                sessionService.kickConnectedClient(actor, LogoutReason.LogoutServerShutdown, reason.ifBlank { "服务器正在关闭维护" })
                ActorAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
