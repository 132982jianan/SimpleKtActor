package game.game.modules.account.manager

import game.game.modules.account.actor.AccountActor
import game.game.modules.player.actor.PlayerActor
import com.google.protobuf.Message
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.constant.GameConstants
import game.common.db.DbAccount
import game.common.log.MsgLog
import game.common.modules.account.config.AccountConfigModule
import game.common.modules.id.IdService
import game.common.modules.sector.SectorService
import game.common.mongo.Db
import game.common.nacos.NodeId
import game.common.proto.ClientMsgProtocol
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.clientMessage.registry.PlayerRequestRegistry
import game.common.context.NodeContext
import game.game.modules.account.actor.AccountActorId
import game.game.modules.account.actor.AccountActorState
import game.game.modules.player.PlayerService
import game.game.modules.session.SessionService
import game.proto.AccountLoginResp
import game.proto.ErrorCode
import game.proto.LogoutReason
import game.proto.PlayerLoginReq
import game.proto.PlayerLoginResp
import game.proto.SectorInfo
import game.proto.SectorListResp
import game.rpc.proto.AccountCommitMigrateAnswer
import game.rpc.proto.AccountCommitMigrateAsk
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

    // 多区服元数据领域入口
    private val sectorService: SectorService
        get() = SingletonFactory.getInst(SectorService::class.java)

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
                .setMessage("游戏服务器正在关闭维护")
                .build(),
        )
    }

    /*
     功能：校验账号并争取本节点登录占位，发现旧会话时触发互踢。
     */
    suspend fun handleLogin(
        actor: AccountActor,
        req: GameAccountLoginAsk,
        spawning: Boolean,
    ): GameAccountLoginAnswer {
        val accountId = actor.actorId.accountId

        // 1. 同节点账号重入时先踢出旧连接并要求客户端重连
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

        // 2. 原子抢占 MongoDB 账号节点占位，首次登录时插入新账号记录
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

        // 3. 占位失败说明账号在其他节点在线，触发跨服踢人或过期占位清理后关闭当前 Actor
        if (dbAccount == null) {
            kickRemoteOrClearStale(accountId, selfGameId, physicalNow)
            actor.close()
            return GameAccountLoginAnswer.newBuilder()
                .setOk(false)
                .setErrorCode(ErrorCode.LoginAlreadyLogin)
                .setMessage("账号正在其他大厅在线，已触发踢出，请重新登录")
                .build()
        }

        // 4. 初始化账号 Actor 状态并向客户端下发默认区服及登录成功响应
        actor.state = AccountActorState(
            dbAccount = dbAccount,
            sessionId = req.sessionId,
        )

        val defaultSector = resolveDefaultSectorInfo(dbAccount)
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
        // 1. 查询当前账号在 MongoDB 中的跨服占位节点
        val existingAccount = Db.dbAccount.findOne(accountId) ?: return
        val oldGameId = existingAccount.gameId ?: return
        if (oldGameId == selfGameId) {
            return
        }

        // 2. 通过 RPC 通知原 Game 节点踢出旧会话
        val kickResp = Cluster.callGame(NodeId(oldGameId)) { stub ->
            stub.kickAccount(
                GameKickAccountAsk.newBuilder()
                    .setAccountId(accountId)
                    .setReason(LogoutReason.LogoutOtherLogin)
                    .setMessage("您的账号在其他设备登录，已被迫下线")
                    .build(),
            )
        }

        // 3. 若目标节点失联且占位超过超时阈值，原子清理残留占位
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
        actor: AccountActor,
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
        actor: AccountActor,
        reason: LogoutReason,
        message: String,
        kickClient: Boolean,
    ) {
        // 1. 校验账号状态，未初始化时直接关闭 Actor
        if (!actor.hasState()) {
            actor.close()
            return
        }
        val state = actor.state
        // 2. 若已登录角色则先等待 PlayerActor 完成下线存盘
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

        // 3. 原子释放 MongoDB 中的账号节点占位
        val clearedAccount = state.dbAccount.copy(gameId = null, loginInstant = null)
        Db.dbAccount.replaceOne(
            field1 = DbAccount::gameId,
            comp1 = state.dbAccount.gameId,
            field2 = DbAccount::loginInstant,
            comp2 = state.dbAccount.loginInstant,
            data = clearedAccount,
        )

        // 4. 按需通知 SessionActor 踢出客户端连接并关闭当前 AccountActor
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
        actor: AccountActor,
        req: AccountHeartbeatAsk,
    ) {
        // 1. 校验账号状态与当前绑定会话是否一致
        if (!actor.hasState()) {
            return
        }
        val state = actor.state
        if (state.sessionId != req.sessionId) {
            return
        }
        // 2. 将心跳异步转发至已登录的 PlayerActor
        val playerId = state.playerId ?: return
        playerService.postPlayerActorHeartbeat(playerId)
    }

    /*
     功能：校验当前账号会话并将协议投递给账号或玩家的处理器。
     */
    suspend fun handleClientMsg(
        actor: AccountActor,
        req: GameClientMsgAsk,
    ) {
        // 1. 校验账号状态与当前会话归属
        if (!actor.hasState()) {
            return
        }
        val state = actor.state
        if (state.sessionId != req.sessionId) {
            return
        }

        // 2. 优先匹配账号级协议处理器，解析失败时回发非法请求响应
        val handler = playerRequestRegistry.find<AccountActor>(req.msgId)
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

        // 3. 非账号级协议在玩家已登录角色后转发给 PlayerActor 处理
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
     功能：返回全部开放多区服列表（含本账号唯一角色的当前归属区服与主城战力摘要）。
     */
    suspend fun handleSectorList(state: AccountActorState) {
        // 1. 查询全部开放区服及当前账号已创建角色的归属区服
        val dbSectorList = sectorService.listAllSectors()
        val existingPlayer = Db.dbPlayer.findOne(state.dbAccount.playerId)
        val boundSectorId = when {
            existingPlayer != null -> existingPlayer.sectorId
            state.dbAccount.sectorId > 0 -> state.dbAccount.sectorId
            else -> 0
        }
        // 2. 组装各区服元数据及本账号在对应区服的角色摘要
        val responseBuilder = SectorListResp.newBuilder()
        for (dbSector in dbSectorList) {
            val hasRoleHere = existingPlayer != null && boundSectorId == dbSector._id
            val sectorBuilder = SectorInfo.newBuilder()
                .setSectorId(dbSector._id)
                .setSectorName(dbSector.sectorName)
                .setStatus(dbSector.state)
                .setHasRole(hasRoleHere)
                .setAllowMigrateIn(dbSector.allowMigrateIn)
                .setCrossBlockId(dbSector.crossBlockId)
            if (hasRoleHere && existingPlayer != null) {
                sectorBuilder
                    .setRoleNickname(existingPlayer.nickname)
                    .setCastleLevel(existingPlayer.slgData.castleLevel)
                    .setPower(existingPlayer.slgData.totalPower)
            }
            responseBuilder.addSectors(sectorBuilder.build())
        }
        // 3. 向客户端下发区服列表响应
        postToClient(state.sessionId, state.dbAccount._id, state.playerId, responseBuilder.build())
    }

    /*
     功能：校验所选区服（限定 1 个账号最多 1 个角色：已有角色自动进入当前归属服，新号允许自选或自动分配推荐服）并通过玩家 Actor 登录角色。
     */
    suspend fun handlePlayerLogin(
        actor: AccountActor,
        request: PlayerLoginReq,
    ) {
        val state = actor.state
        val playerId = state.dbAccount.playerId
        // 1. 解析目标登录区服（已有角色按归属服进入，新号校验自选服或分配推荐服）
        val existingPlayer = Db.dbPlayer.findOne(playerId)

        val resolvedSectorId = if (existingPlayer != null) {
            // 1 账号最多 1 角色：已有角色直接进入其当前所属区服（迁服后自动切至目标服）
            existingPlayer.sectorId
        } else if (state.dbAccount.sectorId > 0) {
            state.dbAccount.sectorId
        } else {
            val requestedId = if (request.sectorId > 0) {
                request.sectorId
            } else {
                sectorService.pickRecommendedSector()._id
            }
            val targetSector = sectorService.findSector(requestedId)
            if (targetSector == null || targetSector.state == 3) {
                val playerLoginResponse = PlayerLoginResp.newBuilder()
                    .setCode(ErrorCode.LoginSectorNotFound)
                    .build()
                postToClient(state.sessionId, state.dbAccount._id, state.playerId, playerLoginResponse)
                return
            }
            requestedId
        }

        // 2. 若账号绑定的区服发生变化则同步更新账号表并累计新服注册数
        if (state.dbAccount.sectorId != resolvedSectorId) {
            val updatedAccount = state.dbAccount.copy(sectorId = resolvedSectorId)
            Db.dbAccount.replace(updatedAccount)
            state.dbAccount = updatedAccount
            if (existingPlayer == null) {
                sectorService.incrementRegisteredCount(resolvedSectorId, 1)
            }
        }

        // 3. 调用 PlayerActor 完成角色登录，失败时回滚登出并通知客户端服务繁忙
        try {
            val login = playerService.callPlayerActorLogin(
                playerId,
                PlayerLoginAsk.newBuilder()
                    .setAccountId(state.dbAccount._id)
                    .setLoginName(state.dbAccount.loginName)
                    .setSessionId(state.sessionId)
                    .setSectorId(resolvedSectorId)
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
     功能：永久迁服成功后通过 Protobuf 通知 AccountActor 原子改写账号所属区服。
     */
    suspend fun callAccountCommitMigrate(
        accountId: String,
        request: AccountCommitMigrateAsk,
    ): AccountCommitMigrateAnswer {
        return actorManagerService.callProto(AccountActorId(accountId), request)
            ?: AccountCommitMigrateAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：在 AccountActor 邮箱内原子改写账号的当前归属区服 ID 并持久化。
     */
    suspend fun handleCommitMigrate(
        actor: AccountActor,
        request: AccountCommitMigrateAsk,
    ): AccountCommitMigrateAnswer {
        // 1. 校验账号 Actor 状态及迁服目标角色 ID 是否匹配
        if (!actor.hasState()) {
            return AccountCommitMigrateAnswer.newBuilder().setOk(false).build()
        }
        val state = actor.state
        if (state.dbAccount.playerId != request.playerId) {
            return AccountCommitMigrateAnswer.newBuilder().setOk(false).build()
        }
        // 2. 更新账号所属区服并持久化至 MongoDB
        val updatedAccount = state.dbAccount.copy(sectorId = request.toSectorId)
        Db.dbAccount.replace(updatedAccount)
        state.dbAccount = updatedAccount
        logger.info {
            "AccountActor 迁服区服更新完成: accountId=${actor.actorId.accountId}, playerId=${request.playerId}, ${request.fromSectorId} -> ${request.toSectorId}"
        }
        return AccountCommitMigrateAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：解析登录响应中的默认推荐区服（已有角色返回角色所在服，否则返回推荐新服）。
     */
    private suspend fun resolveDefaultSectorInfo(dbAccount: DbAccount): SectorInfo {
        // 1. 按已有角色区服、账号绑定区服、推荐新服的优先级解析默认区服
        val existingPlayer = Db.dbPlayer.findOne(dbAccount.playerId)
        val sector = when {
            existingPlayer != null -> sectorService.findSector(existingPlayer.sectorId)
            dbAccount.sectorId > 0 -> sectorService.findSector(dbAccount.sectorId)
            else -> null
        } ?: sectorService.pickRecommendedSector()

        // 2. 组装区服基础信息及已有角色的昵称、城堡等级与战力摘要
        val hasRole = existingPlayer != null
        val builder = SectorInfo.newBuilder()
            .setSectorId(sector._id)
            .setSectorName(sector.sectorName)
            .setStatus(sector.state)
            .setHasRole(hasRole)
            .setAllowMigrateIn(sector.allowMigrateIn)
            .setCrossBlockId(sector.crossBlockId)
        if (hasRole && existingPlayer != null) {
            builder
                .setRoleNickname(existingPlayer.nickname)
                .setCastleLevel(existingPlayer.slgData.castleLevel)
                .setPower(existingPlayer.slgData.totalPower)
        }
        return builder.build()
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
        // 1. 解析下行协议号并序列化消息体后投递给 SessionActor 下发客户端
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
