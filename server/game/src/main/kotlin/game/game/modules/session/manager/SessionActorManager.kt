package game.game.modules.session.manager

import game.game.modules.session.actor.SessionActor
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.session.actor.SessionActorId
import game.game.modules.session.actor.SessionActorState
import game.rpc.proto.SessionClientMsgAsk
import game.rpc.proto.SessionConnectedAsk
import game.rpc.proto.SessionDisconnectedAsk
import game.rpc.proto.SessionKickAsk
import game.rpc.proto.SessionPushAnswer
import game.rpc.proto.SessionPushAsk
import game.rpc.proto.SessionShutdownAsk
import game.rpc.proto.SessionSyncGameTimeAsk
import io.netty.channel.Channel

/*
 功能：SessionActor 生命周期与全 Protobuf 邮箱投递管理器。
 */
object SessionActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    /*
     功能：投递客户端上行 Protobuf 消息至对应 SessionActor。
     */
    fun postSessionActorClientMsg(sessionId: Long, sessionClientMsgAsk: SessionClientMsgAsk) {
        actorManagerService.postProto(SessionActorId(sessionId), sessionClientMsgAsk)
    }

    /*
     功能：投递连接断开 Protobuf 事件至对应 SessionActor。
     */
    fun postSessionActorDisconnected(sessionId: Long, reason: String) {
        actorManagerService.postProto(
            SessionActorId(sessionId),
            SessionDisconnectedAsk.newBuilder().setReason(reason).build(),
        )
    }

    /*
     功能：直接透传 SessionPushAsk Protobuf 向指定客户端连接推送消息。
     */
    fun postSessionActorPush(sessionPushAsk: SessionPushAsk): SessionPushAnswer {
        val ok = actorManagerService.postProto(SessionActorId(sessionPushAsk.sessionId), sessionPushAsk) != null
        return SessionPushAnswer.newBuilder().setOk(ok).build()
    }

    /*
     功能：直接透传 SessionKickAsk Protobuf 踢出指定客户端会话。
     */
    fun postSessionActorKick(sessionKickAsk: SessionKickAsk) {
        actorManagerService.postProto(SessionActorId(sessionKickAsk.sessionId), sessionKickAsk)
    }

    /*
     功能：向本节点全部在线 SessionActor 广播同步逻辑时间消息。
     */
    fun postAllSessionActorSyncGameTime() {
        actorManagerService.broadcastProto(SessionActorId::class, SessionSyncGameTimeAsk.getDefaultInstance())
    }

    /*
     功能：停服时以 Protobuf 广播关闭本节点全部 SessionActor。
     */
    suspend fun callAllSessionActorShutdown() {
        actorManagerService.finalizeProto(
            SessionActorId::class,
            SessionShutdownAsk.newBuilder().setReason("服务器正在关闭维护").build(),
        )
    }

    // Netty Channel 只保存在本地会话状态，握手通知仍通过 Protobuf 邮箱投递。
    fun postSessionActorConnected(sessionId: Long, channel: Channel) {
        actorManagerService.postProto(
            SessionActorId(sessionId),
            SessionConnectedAsk.getDefaultInstance(),
            initialState = SessionActorState(channel),
        )
    }
}
