package game.game.modules.session.manager

import com.google.protobuf.ByteString
import com.google.protobuf.Message
import game.common.actor.Actor
import game.common.log.MsgLog
import game.common.proto.ClientMsgProtocol
import game.common.proto.ProtoHelper
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.clientMessage.registry.PlayerRequestRegistry
import game.game.modules.account.AccountService
import game.game.modules.session.model.SessionActorId
import game.game.modules.session.model.SessionActorState
import game.proto.AccountFailPush
import game.proto.AccountLoginReq
import game.proto.AccountLogoutPush
import game.proto.ErrorCode
import game.proto.LoginType
import game.proto.LogoutReason
import game.proto.MsgId
import game.rpc.proto.GameAccountLoginAsk
import game.rpc.proto.GameAccountLogoutAsk
import game.rpc.proto.GameClientMsgAsk
import game.rpc.proto.SessionClientMsgAsk
import game.rpc.proto.SessionPushAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import io.netty.channel.ChannelFutureListener

/*
 功能：本地会话协议路由管理器，负责逻辑时钟心跳、登录校验与本机账号消息投递。
 */
object SessionRouteManager : IService {
    private val accountService: AccountService
        get() = SingletonFactory.getInst(AccountService::class.java)

    private val playerRequestRegistry: PlayerRequestRegistry
        get() = SingletonFactory.getInst(PlayerRequestRegistry::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    /*
     功能：处理客户端上行业务消息（心跳/账号登录/投递本机账号）。
     */
    suspend fun handleClientMsg(
        actor: Actor<SessionActorId, SessionActorState>,
        req: SessionClientMsgAsk,
    ) {
        val state = actor.state
        val msgId = req.msgId

        val handler = playerRequestRegistry.find<Actor<SessionActorId, SessionActorState>>(msgId)
        if (handler != null) {
            if (!handler.dispatchPlayerRequest(actor, req.body, state.accountId, state.playerId)) {
                sendAccountFail(actor, ErrorCode.LoginInvalidAccount, "登录请求格式非法")
            }
            return
        }

        val accountId = state.accountId
        if (accountId == null) {
            MsgLog.logClientRecvBytes(null, null, msgId, req.body)
            logger.warn { "未登录会话发送业务消息被忽略: ${actor.actorId}, msgId=$msgId" }
            sendAccountFail(actor, ErrorCode.ErrNotLoggedIn, "请先完成账号登录")
            return
        }

        accountService.postAccountActorClientMsg(
            GameClientMsgAsk.newBuilder()
                .setAccountId(accountId)
                .setSessionId(actor.actorId.sessionId)
                .setMsgId(msgId)
                .setBody(req.body)
                .build(),
        )
    }

    /*
     功能：处理来自账号或玩家 Actor 的下行推送，同步会话账号/角色标识并写出 WebSocket 消息。
     */
    fun handlePush(
        state: SessionActorState,
        request: SessionPushAsk,
    ) {
        if (request.accountId.isNotBlank()) {
            state.accountId = request.accountId
        }
        if (request.playerId > 0L) {
            state.playerId = request.playerId
        }
        val effectiveAccountId = request.accountId.ifBlank { state.accountId }
        val effectivePlayerId = if (request.playerId > 0L) {
            request.playerId
        } else {
            state.playerId
        }
        writeClientBytes(state, request.msgId, request.body, effectiveAccountId, effectivePlayerId)
    }

    /*
     功能：将强类型客户端响应或推送写入当前 WebSocket 连接并打印 [SEND] 日志。
     */
    fun writeClientMessage(
        state: SessionActorState,
        message: Message,
        closeAfterWrite: Boolean = false,
    ) {
        if (!state.channel.isActive) {
            return
        }
        val msgId = ClientMsgProtocol.resolveOutboundMsgId(message)
        MsgLog.logClientSend(state.accountId, state.playerId, msgId, message)
        val writeFuture = state.channel.writeAndFlush(ProtoHelper.wrap(message))
        if (closeAfterWrite) {
            writeFuture.addListener(ChannelFutureListener.CLOSE)
        }
    }

    /*
     功能：将已编码的客户端协议字节写入当前 WebSocket 连接并打印 [SEND] 日志。
     */
    fun writeClientBytes(
        state: SessionActorState,
        msgId: MsgId,
        body: ByteString,
        accountId: String? = state.accountId,
        playerId: Long? = state.playerId,
    ) {
        if (!state.channel.isActive) {
            return
        }
        MsgLog.logClientSendBytes(accountId, playerId, msgId, body)
        state.channel.writeAndFlush(ProtoHelper.wrapBytes(msgId, body))
    }

    /*
     功能：执行踢出会话逻辑，下发登出原因并关闭底层 WebSocket 与 Actor。
     */
    fun handleKick(
        actor: Actor<SessionActorId, SessionActorState>,
        reason: LogoutReason,
        message: String,
    ) {
        val state = actor.state
        state.kicked = true
        val push = AccountLogoutPush.newBuilder()
            .setReason(reason)
            .setMessage(message)
            .build()
        writeClientMessage(state, push, closeAfterWrite = true)
        actor.close()
    }

    /*
     功能：处理客户端连接断开事件，通知本机 AccountActor 执行账号下线并销毁 SessionActor。
     */
    suspend fun handleDisconnected(actor: Actor<SessionActorId, SessionActorState>) {
        val state = actor.state
        val accountId = state.accountId
        if (!state.kicked && accountId != null) {
            accountService.callAccountActorLogout(
                GameAccountLogoutAsk.newBuilder()
                    .setAccountId(accountId)
                    .setSessionId(actor.actorId.sessionId)
                    .setReason(LogoutReason.LogoutNormal)
                    .build(),
            )
        }
        actor.close()
        logger.debug { "SessionActor 下线: ${actor.actorId}, accountId=$accountId" }
    }

    /*
     功能：校验账号登录并建立当前 Game 会话的账号绑定。
     */
    suspend fun handleAccountLogin(
        actor: Actor<SessionActorId, SessionActorState>,
        request: AccountLoginReq,
    ) {
        val state = actor.state

        val trimmedName = request.loginName.trim()
        if (trimmedName.isEmpty() || trimmedName.length > 32) {
            sendAccountFail(actor, ErrorCode.LoginInvalidAccount, "账号名长度需在 1~32 个字符之间")
            return
        }

        val loginType = if (request.loginType == LoginType.LoginUnknown) {
            LoginType.LoginDebug
        } else {
            request.loginType
        }
        val accountId = "${loginType.name}_$trimmedName"

        if (state.accountId != null) {
            sendAccountFail(actor, ErrorCode.LoginAlreadyLogin, "当前连接已登录")
            return
        }
        val loginResp = accountService.callAccountActorLogin(
            GameAccountLoginAsk.newBuilder()
                .setAccountId(accountId)
                .setLoginName(trimmedName)
                .setSessionId(actor.actorId.sessionId)
                .build(),
        )

        if (!loginResp.ok) {
            val code = if (loginResp.errorCode == ErrorCode.ErrOk) {
                ErrorCode.ErrUnknown
            } else {
                loginResp.errorCode
            }
            sendAccountFail(actor, code, loginResp.message.ifBlank { "账号登录失败" })
            return
        }

        state.accountId = accountId
        logger.info { "Game 账号登录成功: ${actor.actorId}, accountId=$accountId" }
    }

    /*
     功能：向当前会话发送账号登录失败的原因。
     */
    private fun sendAccountFail(
        actor: Actor<SessionActorId, SessionActorState>,
        code: ErrorCode,
        message: String,
    ) {
        val push = AccountFailPush.newBuilder()
            .setCode(code)
            .setMessage(message)
            .build()
        writeClientMessage(actor.state, push)
    }
}
