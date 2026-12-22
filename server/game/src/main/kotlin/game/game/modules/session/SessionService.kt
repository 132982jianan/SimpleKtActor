package game.game.modules.session

import game.game.modules.account.actor.AccountActor
import game.game.modules.session.actor.SessionActor
import game.common.actor.Actor
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.common.time.IGameTimeListener
import game.game.modules.account.AccountService
import game.game.modules.session.manager.SessionActorManager
import game.game.modules.session.manager.SessionRouteManager
import game.game.modules.session.actor.SessionActorId
import game.game.modules.session.actor.SessionActorState
import game.proto.AccountLoginReq
import game.proto.ClientMsg
import game.proto.GameTimeSyncPush
import game.proto.HeartBeatResp
import game.proto.LogoutReason
import game.rpc.proto.SessionClientMsgAsk
import game.rpc.proto.SessionKickAsk
import game.rpc.proto.SessionPushAnswer
import game.rpc.proto.SessionPushAsk
import io.netty.channel.Channel

/*
 功能：Game 会话管理模块的唯一对外领域服务入口。
 */
object SessionService : IGameTimeListener {
    private val sessionRouteManager: SessionRouteManager
        get() = SingletonFactory.getInst(SessionRouteManager::class.java)

    private val accountService: AccountService
        get() = SingletonFactory.getInst(AccountService::class.java)

    // 会话 Actor 生命周期与消息投递管理器
    private val sessionActorManager: SessionActorManager
        get() = SingletonFactory.getInst(SessionActorManager::class.java)

    /*
     功能：受理客户端完成加密握手后的上线事件。
     */
    fun postSessionActorConnected(sessionId: Long, channel: Channel) {
        sessionActorManager.postSessionActorConnected(sessionId, channel)
    }

    /*
     功能：受理客户端上行业务 Protobuf 消息。
     */
    fun postSessionActorClientMsg(sessionId: Long, req: SessionClientMsgAsk) {
        sessionActorManager.postSessionActorClientMsg(sessionId, req)
    }

    /*
     功能：受理客户端连接断开事件。
     */
    fun postSessionActorDisconnected(sessionId: Long, reason: String = "channel_inactive") {
        sessionActorManager.postSessionActorDisconnected(sessionId, reason)
    }

    /*
     功能：向指定客户端会话推送下行 Protobuf 消息。
     */
    fun postSessionActorPush(request: SessionPushAsk): SessionPushAnswer {
        return sessionActorManager.postSessionActorPush(request)
    }

    /*
     功能：踢出指定客户端会话并关闭连接。
     */
    fun postSessionActorKick(request: SessionKickAsk) {
        sessionActorManager.postSessionActorKick(request)
    }

    /*
     功能：停服时优雅关闭本节点全部会话。
     */
    suspend fun callAllSessionActorShutdown() {
        sessionActorManager.callAllSessionActorShutdown()
    }

    /*
     功能：校验账号登录并建立当前 Game 会话的账号绑定。
     */
    suspend fun handleAccountLogin(
        actor: SessionActor,
        request: AccountLoginReq,
    ) {
        sessionRouteManager.handleAccountLogin(actor, request)
    }

    /*
     功能：处理该连接收到的客户端消息，并将已登录请求转给本机账号。
     */
    suspend fun dispatchSessionRequest(
        actor: SessionActor,
        req: SessionClientMsgAsk,
    ) {
        sessionRouteManager.handleClientMsg(actor, req)
    }

    /*
     功能：释放断开连接的会话，并通知账号完成下线。
     */
    suspend fun closeDisconnectedSession(actor: SessionActor) {
        sessionRouteManager.handleDisconnected(actor)
    }

    /*
     功能：向被踢出的客户端发送登出原因并关闭连接。
     */
    fun kickConnectedClient(
        actor: SessionActor,
        reason: LogoutReason,
        message: String,
    ) {
        sessionRouteManager.handleKick(actor, reason, message)
    }

    /*
     功能：响应逻辑时间变更通知，向本节点全部在线会话广播同步最新逻辑时间。
     */
    override fun onGameTimeApplied() {
        sessionActorManager.postAllSessionActorSyncGameTime()
    }

    /*
     功能：向指定客户端会话推送当前服务端逻辑时间。
     */
    fun pushGameTime(state: SessionActorState) {
        val push = GameTimeSyncPush.newBuilder().setServerTime(GameClock.nowMillis()).build()
        sessionRouteManager.writeClientMessage(state, push)
    }

    /*
     功能：回复客户端心跳和当前逻辑时间；已登录会话顺带通知 AccountActor 驱动玩家分钟级心跳检测。
     */
    fun handleHeartBeat(actor: SessionActor) {
        val state = actor.state
        val heartBeatResponse = HeartBeatResp.newBuilder()
            .setServerTime(GameClock.nowMillis())
            .build()
        sessionRouteManager.writeClientMessage(state, heartBeatResponse)
        val accountId = state.accountId
        if (accountId != null) {
            accountService.postAccountActorHeartbeat(accountId, actor.actorId.sessionId)
        }
    }

    /*
     功能：在 SessionActor 邮箱内写出下行推送消息并同步会话标识。
     */
    fun pushClientBytes(state: SessionActorState, request: SessionPushAsk) {
        sessionRouteManager.handlePush(state, request)
    }

    /*
     功能：将已封装的客户端协议写入当前 WebSocket 连接。
     */
    fun writeClientMessage(state: SessionActorState, message: ClientMsg) {
        sessionRouteManager.writeClientBytes(state, message.msgId, message.body)
    }
}
