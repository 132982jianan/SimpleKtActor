package game.game.modules.session.manager

import game.game.modules.account.actor.AccountActor
import game.game.modules.session.actor.SessionActor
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
import game.game.modules.session.actor.SessionActorId
import game.game.modules.session.actor.SessionActorState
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
        actor: SessionActor,
        req: SessionClientMsgAsk,
    ) {
        // 1. 优先查找会话级直连处理器（如心跳、账号登录）并直接执行
        val state = actor.state
        val msgId = req.msgId

        val handler = playerRequestRegistry.find<SessionActor>(msgId)
        if (handler != null) {
            if (!handler.dispatchPlayerRequest(actor, req.body, state.accountId, state.playerId)) {
                sendAccountFail(actor, ErrorCode.LoginInvalidAccount, "登录请求格式非法")
            }
            return
        }

        // 2. 校验当前会话已完成账号登录，未登录则记录告警并拒绝
        val accountId = state.accountId
        if (accountId == null) {
            MsgLog.logClientRecvBytes(null, null, msgId, req.body)
            logger.warn { "未登录会话发送业务消息被忽略: ${actor.actorId}, msgId=$msgId" }
            sendAccountFail(actor, ErrorCode.ErrNotLoggedIn, "请先完成账号登录")
            return
        }

        // 3. 将业务消息投递至本机对应的 AccountActor 邮箱处理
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
        // 1. 同步更新会话绑定的账号与角色标识
        if (request.accountId.isNotBlank()) {
            state.accountId = request.accountId
        }
        if (request.playerId > 0L) {
            state.playerId = request.playerId
        }
        // 2. 确定日志归属标识并将下行协议字节写入 WebSocket 通道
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
        // 1. 校验底层连接存活并解析出站协议号打印日志
        if (!state.channel.isActive) {
            return
        }
        val msgId = ClientMsgProtocol.resolveOutboundMsgId(message)
        MsgLog.logClientSend(state.accountId, state.playerId, msgId, message)
        // 2. 写出并刷新消息，必要时在发送完成后关闭连接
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
        actor: SessionActor,
        reason: LogoutReason,
        message: String,
    ) {
        // 1. 标记会话已被踢出并下发登出原因推送（写完即断连）
        val state = actor.state
        state.kicked = true
        val push = AccountLogoutPush.newBuilder()
            .setReason(reason)
            .setMessage(message)
            .build()
        writeClientMessage(state, push, closeAfterWrite = true)
        // 2. 关闭当前 SessionActor
        actor.close()
    }

    /*
     功能：处理客户端连接断开事件，通知本机 AccountActor 执行账号下线并销毁 SessionActor。
     */
    suspend fun handleDisconnected(actor: SessionActor) {
        // 1. 若属于正常断线且已绑定账号，通知本机 AccountActor 执行下线清理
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
        // 2. 销毁当前 SessionActor 并记录下线日志
        actor.close()
        logger.debug { "SessionActor 下线: ${actor.actorId}, accountId=$accountId" }
    }

    /*
     功能：校验账号登录并建立当前 Game 会话的账号绑定。
     */
    suspend fun handleAccountLogin(
        actor: SessionActor,
        request: AccountLoginReq,
    ) {
        // 1. 校验账号名合法性、拼装全局 accountId 并防重复登录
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
        // 2. 调用本机 AccountActor 执行账号占位、互踢与登录校验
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

        // 3. 登录成功后将账号绑定到当前会话状态
        state.accountId = accountId
        logger.info { "Game 账号登录成功: ${actor.actorId}, accountId=$accountId" }
    }

    /*
     功能：向当前会话发送账号登录失败的原因。
     */
    private fun sendAccountFail(
        actor: SessionActor,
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
