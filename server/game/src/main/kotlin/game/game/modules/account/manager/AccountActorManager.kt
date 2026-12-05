package game.game.modules.account.manager

import com.google.protobuf.Message
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.constant.GameConstants
import game.common.db.DbAccount
import game.common.log.MsgLog
import game.common.modules.account.config.AccountConfigModule
import game.common.modules.id.IdService
import game.common.mongo.Db
import game.common.nacos.NodeId
import game.common.proto.ClientMsgProtocol
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.clientMessage.registry.PlayerRequestRegistry
import game.common.context.NodeContext
import game.game.modules.account.model.AccountActorId
import game.game.modules.account.model.AccountActorState
import game.game.modules.player.PlayerService
import game.game.modules.session.SessionService
import game.proto.AccountLoginResp
import game.proto.ErrorCode
import game.proto.LogoutReason
import game.proto.PlayerLoginReq
import game.proto.PlayerLoginResp
import game.proto.SectorListResp
import game.rpc.proto.AccountHeartbeatAsk
import game.rpc.proto.GameAccountLoginAnswer
import game.rpc.proto.GameAccountLoginAsk
import game.rpc.proto.GameAccountLogoutAnswer
import game.rpc.proto.GameAccountLogoutAsk
import game.rpc.proto.GameClientMsgAnswer
import game.rpc.proto.GameClientMsgAsk
import game.rpc.proto.GameKickAccountAnswer
import game.rpc.proto.GameKickAccountAsk
import game.rpc.proto.PlayerClientMsgAsk
import game.rpc.proto.PlayerLoginAsk
import game.rpc.proto.PlayerLogoutAsk
import game.rpc.proto.SessionKickAsk
import game.rpc.proto.SessionPushAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException

/*
 功能：AccountActor 生命周期、MongoDB 原子占位互踢与全 Protobuf 邮箱投递管理器。
 */
object AccountActorManager : IService {
    private val sessionService: SessionService
        get() = SingletonFactory.getInst(SessionService::class.java)

    private val playerRequestRegistry: PlayerRequestRegistry
        get() = SingletonFactory.getInst(PlayerRequestRegistry::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    // 跨模块玩家领域唯一入口
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：直接透传 GameAccountLoginAsk Protobuf 执行账号登录原子占位。
     */
    suspend fun callAccountActorLogin(request: GameAccountLoginAsk): GameAccountLoginAnswer {
        return actorManagerService.callProto(AccountActorId(request.accountId), request)
            ?: GameAccountLoginAnswer.newBuilder()
                .setOk(false)
                .setErrorCode(ErrorCode.ErrServerBusy)
                .setMessage("账号服务暂不可用")
                .build()
    }

    /*
     功能：直接透传 GameAccountLogoutAsk Protobuf 执行账号登出清理。
     */
    suspend fun callAccountActorLogout(request: GameAccountLogoutAsk): GameAccountLogoutAnswer {
        return actorManagerService.callProto(AccountActorId(request.accountId), request)
            ?: GameAccountLogoutAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：直接透传 GameClientMsgAsk Protobuf 异步投递客户端上行消息。
     */
    fun postAccountActorClientMsg(request: GameClientMsgAsk): GameClientMsgAnswer {
        val ok = actorManagerService.postProto(AccountActorId(request.accountId), request) != null
        return GameClientMsgAnswer.newBuilder().setOk(ok).build()
    }

    /*
     功能：直接透传 GameKickAccountAsk Protobuf 踢出旧连接。
     */
    suspend fun callAccountActorKick(request: GameKickAccountAsk): GameKickAccountAnswer {
        return actorManagerService.callProto(AccountActorId(request.accountId), request)
            ?: GameKickAccountAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：停服时通过 Protobuf 广播踢出本节点全部在线账号并等待优雅落库完成。
     */
    suspend fun callAllAccountActorShutdown() {
        actorManagerService.finalizeProto(
            AccountActorId::class,
            GameKickAccountAsk.newBuilder()
                .setReason(LogoutReason.LogoutServerShutdown)
                .setMessage("大厅服务器正在关闭维护")
                .build(),
        )
    }

    /*
     功能：校验账号并争取本节点登录占位，发现旧会话时触发互踢。
     */
    suspend fun handleLogin(
        actor: Actor<AccountActorId, AccountActorState>,
        req: GameAccountLoginAsk,
        spawning: Boolean,
    ): GameAccountLoginAnswer {
        val accountId = actor.actorId.accountId

        if (!spawning) {
            logger.info { "同 Game 账号重入互踢: accountId=$accountId" }
            performAccountLogout(
                actor = actor,
                reason = LogoutReason.LogoutOtherLogin,
                message = "您的账号在其他设备登录，已被迫下线",
                kickClient = true,
            )
            return GameAccountLoginAnswer.newBuilder()
                .setOk(false)
                .setErrorCode(ErrorCode.LoginAlreadyLogin)
                .setMessage("账号已在线，已将旧连接踢下线，请重新登录")
                .build()
        }

        val selfGameId = NodeContext.selfNodeIdValue
        val physicalNow = GameClock.systemNowMillis()
        var dbAccount = Db.dbAccount.findOneNullAndUpdate(
            id = accountId,
            field1 = DbAccount::gameId,
            comp1 = selfGameId,
            set1 = selfGameId,
            field2 = DbAccount::loginInstant,
            set2 = Instant.fromEpochMilliseconds(physicalNow),
        )

        if (dbAccount == null) {
            val newAccount = DbAccount(
                _id = accountId,
                loginName = req.loginName,
                gameId = selfGameId,
                loginInstant = Instant.fromEpochMilliseconds(physicalNow),
                playerId = idService.newPlayerId().long,
                createdAt = GameClock.now(),
            )
            val inserted = Db.dbAccount.insert(newAccount)
            if (inserted) {
                dbAccount = newAccount
            }
        }

        if (dbAccount == null) {
            kickRemoteOrClearStale(accountId, selfGameId, physicalNow)
            actor.close()
            return GameAccountLoginAnswer.newBuilder()
                .setOk(false)
                .setErrorCode(ErrorCode.LoginAlreadyLogin)
                .setMessage("账号正在其他大厅在线，已触发踢出，请重新登录")
                .build()
        }

        actor.state = AccountActorState(
            dbAccount = dbAccount,
            sessionId = req.sessionId,
        )

        val defaultSector = AccountConfigModule.defaultSector
        val accountLoginResponse = AccountLoginResp.newBuilder()
            .setAccountId(accountId)
            .setDefaultSector(defaultSector)
            .build()
        postToClient(req.sessionId, accountId, null, accountLoginResponse)
        logger.info { "AccountActor 登录占位成功: accountId=$accountId, gameId=$selfGameId" }
        return GameAccountLoginAnswer.newBuilder()
            .setOk(true)
            .setErrorCode(ErrorCode.ErrOk)
            .setMessage("")
            .build()
    }

    /*
     功能：请求原 Game 踢出旧会话，节点失联且占位过期时清理该占位。
     */
    private suspend fun kickRemoteOrClearStale(accountId: String, selfGameId: Int, physicalNow: Long) {
        val existingAccount = Db.dbAccount.findOne(accountId) ?: return
        val oldGameId = existingAccount.gameId ?: return
        if (oldGameId == selfGameId) {
            return
        }

        val kickResp = Cluster.callGame(NodeId(oldGameId)) { stub ->
            stub.kickAccount(
                GameKickAccountAsk.newBuilder()
                    .setAccountId(accountId)
                    .setReason(LogoutReason.LogoutOtherLogin)
                    .setMessage("您的账号在其他设备登录，已被迫下线")
                    .build(),
            )
        }

        val kicked = kickResp != null
        val lastLogin = existingAccount.loginInstant?.toEpochMilliseconds() ?: 0L
        if (!kicked && lastLogin + GameConstants.ACCOUNT_STALE_OCCUPANCY_MS < physicalNow) {
            Db.dbAccount.findOneAndUpdate(
                id = accountId,
                field1 = DbAccount::gameId,
                comp1 = existingAccount.gameId,
                set1 = null,
                field2 = DbAccount::loginInstant,
                comp2 = existingAccount.loginInstant,
                set2 = null,
            )
            logger.warn { "目标 Game 失联且占位超 1 分钟，已原子清理过期占位: accountId=$accountId, oldGameId=$oldGameId" }
        }
    }

    /*
     功能：检查断线会话是否仍属于该账号，再释放账号占位。
     */
    suspend fun handleLogout(
        actor: Actor<AccountActorId, AccountActorState>,
        req: GameAccountLogoutAsk,
    ) {
        if (!actor.hasState()) {
            actor.close()
            return
        }
        if (actor.state.sessionId != req.sessionId) {
            return
        }
        performAccountLogout(actor, req.reason, "连接断开", kickClient = false)
    }

    /*
     功能：等待玩家下线保存，释放账号占位并按退出原因处理连接。
     */
    suspend fun performAccountLogout(
        actor: Actor<AccountActorId, AccountActorState>,
        reason: LogoutReason,
        message: String,
        kickClient: Boolean,
    ) {
        if (!actor.hasState()) {
            actor.close()
            return
        }
        val state = actor.state
        val playerId = state.playerId
        if (playerId != null) {
            playerService.callPlayerActorLogout(
                playerId,
                PlayerLogoutAsk.newBuilder()
                    .setSessionId(state.sessionId)
                    .setReason(reason)
                    .build(),
            )
            state.playerId = null
        }

        val clearedAccount = state.dbAccount.copy(gameId = null, loginInstant = null)
        Db.dbAccount.replaceOne(
            field1 = DbAccount::gameId,
            comp1 = state.dbAccount.gameId,
            field2 = DbAccount::loginInstant,
            comp2 = state.dbAccount.loginInstant,
            data = clearedAccount,
        )

        if (kickClient) {
            sessionService.postSessionActorKick(
                SessionKickAsk.newBuilder()
                    .setSessionId(state.sessionId)
                    .setReason(reason)
                    .setMessage(message)
                    .build(),
            )
        }
        actor.close()
        logger.info { "AccountActor 已登出并释放占位: accountId=${actor.actorId.accountId}, reason=$reason" }
    }

    /*
     功能：将已登录会话的心跳异步投递到本机 AccountActor。
     */
    fun postAccountActorHeartbeat(accountId: String, sessionId: Long) {
        actorManagerService.postProto(
            AccountActorId(accountId),
            AccountHeartbeatAsk.newBuilder().setSessionId(sessionId).build(),
        )
    }

    /*
     功能：核对当前账号会话并将心跳转发至在线 PlayerActor。
     */
    fun handleHeartbeat(
        actor: Actor<AccountActorId, AccountActorState>,
        req: AccountHeartbeatAsk,
    ) {
        if (!actor.hasState()) {
            return
        }
        val state = actor.state
        if (state.sessionId != req.sessionId) {
            return
        }
        val playerId = state.playerId ?: return
        playerService.postPlayerActorHeartbeat(playerId)
    }

    /*
     功能：校验当前账号会话并将协议投递给账号或玩家的处理器。
     */
    suspend fun handleClientMsg(
        actor: Actor<AccountActorId, AccountActorState>,
        req: GameClientMsgAsk,
    ) {
        if (!actor.hasState()) {
            return
        }
        val state = actor.state
        if (state.sessionId != req.sessionId) {
            return
        }

        val handler = playerRequestRegistry.find<Actor<AccountActorId, AccountActorState>>(req.msgId)
        if (handler != null) {
            if (!handler.dispatchPlayerRequest(actor, req.body, actor.actorId.accountId, state.playerId)) {
                val reply = ClientMsgProtocol.buildInvalidRequestReply(req.msgId)
                sessionService.postSessionActorPush(
                    SessionPushAsk.newBuilder()
                        .setSessionId(state.sessionId)
                        .setMsgId(reply.msgId)
                        .setBody(reply.body)
                        .setAccountId(actor.actorId.accountId)
                        .setPlayerId(state.playerId ?: 0L)
                        .build(),
                )
            }
            return
        }

        val playerId = state.playerId
        if (playerId == null) {
            MsgLog.logClientRecvBytes(actor.actorId.accountId, null, req.msgId, req.body)
            logger.warn { "玩家尚未进入 1 服，忽略消息: accountId=${actor.actorId.accountId}, msgId=${req.msgId}" }
            return
        }
        playerService.postPlayerActorClientMsg(
            playerId,
            PlayerClientMsgAsk.newBuilder()
                .setSessionId(state.sessionId)
                .setMsgId(req.msgId)
                .setBody(req.body)
                .build(),
        )
    }

    /*
     功能：返回可进入的区服列表。
     */
    fun handleSectorList(state: AccountActorState) {
        val sectorListResponse = SectorListResp.newBuilder()
            .addSectors(AccountConfigModule.defaultSector)
            .build()
        postToClient(state.sessionId, state.dbAccount._id, state.playerId, sectorListResponse)
    }

    /*
     功能：校验所选区服并通过玩家 Actor 登录角色。
     */
    suspend fun handlePlayerLogin(
        actor: Actor<AccountActorId, AccountActorState>,
        request: PlayerLoginReq,
    ) {
        val state = actor.state

        if (request.sectorId != AccountConfigModule.defaultSector.sectorId) {
            val playerLoginResponse = PlayerLoginResp.newBuilder()
                .setCode(ErrorCode.LoginSectorNotFound)
                .build()
            postToClient(state.sessionId, state.dbAccount._id, state.playerId, playerLoginResponse)
            return
        }

        val playerId = state.dbAccount.playerId
        try {
            val login = playerService.callPlayerActorLogin(
                playerId,
                PlayerLoginAsk.newBuilder()
                    .setAccountId(state.dbAccount._id)
                    .setLoginName(state.dbAccount.loginName)
                    .setSessionId(state.sessionId)
                    .setSectorId(request.sectorId)
                    .build(),
            )
            check(login.ok) { "玩家登录未完成：playerId=$playerId" }
            state.playerId = playerId
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.error(failure) { "玩家登录初始化失败：playerId=$playerId" }
            playerService.callPlayerActorLogout(playerId, PlayerLogoutAsk.newBuilder().setSessionId(state.sessionId).build())
            state.playerId = null
            postToClient(
                state.sessionId,
                state.dbAccount._id,
                null,
                PlayerLoginResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
            )
        }
    }

    /*
     功能：将业务响应或推送发送给玩家当前绑定的客户端连接。
     */
    private fun postToClient(
        sessionId: Long,
        accountId: String,
        playerId: Long?,
        message: Message,
    ) {
        sessionService.postSessionActorPush(
            SessionPushAsk.newBuilder()
                .setSessionId(sessionId)
                .setMsgId(ClientMsgProtocol.resolveOutboundMsgId(message))
                .setBody(message.toByteString())
                .setAccountId(accountId)
                .setPlayerId(playerId ?: 0L)
                .build(),
        )
    }

}
