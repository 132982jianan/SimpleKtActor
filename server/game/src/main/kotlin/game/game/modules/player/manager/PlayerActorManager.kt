package game.game.modules.player.manager

import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.db.DbPlayer
import game.common.modules.account.config.AccountConfigModule
import game.common.modules.gomoku.config.GomokuConfigModule
import game.common.modules.player.PlayerOnlineService
import game.common.modules.player.config.PlayerConfigModule
import game.common.mongo.Db
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.common.context.NodeContext
import game.game.modules.player.manager.PlayerSyncManager
import game.game.modules.item.ItemService
import game.game.modules.mail.MailService
import game.game.modules.slg.SlgService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorId
import game.game.modules.player.actor.PlayerActorState
import game.game.modules.player.model.Player
import game.game.modules.rank.RankService
import game.proto.ErrorCode
import game.proto.GameType
import game.proto.PlayerLoginFinishPush
import game.proto.PlayerLoginResp
import game.rpc.proto.BallRoomDisconnectAsk
import game.rpc.proto.BallRoomReconnectAsk
import game.rpc.proto.CenterPlayerOfflineAsk
import game.rpc.proto.CenterPlayerOnlineAsk
import game.rpc.proto.DdzRoomPlayerOfflineAsk
import game.rpc.proto.DdzRoomPlayerReconnectAsk
import game.rpc.proto.FishRoomPlayerOfflineAsk
import game.rpc.proto.FishRoomPlayerReconnectAsk
import game.rpc.proto.GameAuctionSellerPayoutAnswer
import game.rpc.proto.GameAuctionSellerPayoutAsk
import game.rpc.proto.GameBallMatchSuccessAnswer
import game.rpc.proto.GameBallMatchSuccessAsk
import game.rpc.proto.GameBallSettleAnswer
import game.rpc.proto.GameBallSettleAsk
import game.rpc.proto.GameBatchPushAnswer
import game.rpc.proto.GameBatchPushAsk
import game.rpc.proto.GameBroadcastAnswer
import game.rpc.proto.GameBroadcastAsk
import game.rpc.proto.GameDdzMatchSuccessAnswer
import game.rpc.proto.GameDdzMatchSuccessAsk
import game.rpc.proto.GameDdzSettleAnswer
import game.rpc.proto.GameDdzSettleAsk
import game.rpc.proto.GameFishRewardBatchAnswer
import game.rpc.proto.GameFishRewardBatchAsk
import game.rpc.proto.GameFishSeatLeaveSettleAnswer
import game.rpc.proto.GameFishSeatLeaveSettleAsk
import game.rpc.proto.GameGomokuMatchSuccessAnswer
import game.rpc.proto.GameGomokuMatchSuccessAsk
import game.rpc.proto.GameGomokuSettleAnswer
import game.rpc.proto.GameGomokuSettleAsk
import game.rpc.proto.GameGuildChangedAsk
import game.rpc.proto.GameMjMatchSuccessAnswer
import game.rpc.proto.GameMjMatchSuccessAsk
import game.rpc.proto.GameMjSettleAnswer
import game.rpc.proto.GameMjSettleAsk
import game.rpc.proto.GameMobaCustomLobbyLeftAnswer
import game.rpc.proto.GameMobaCustomLobbyLeftAsk
import game.rpc.proto.GameMobaInvitePushAnswer
import game.rpc.proto.GameMobaInvitePushAsk
import game.rpc.proto.GameMobaMatchSuccessAnswer
import game.rpc.proto.GameMobaMatchSuccessAsk
import game.rpc.proto.GameMobaSettleAnswer
import game.rpc.proto.GameMobaSettleAsk
import game.rpc.proto.GamePushPlayerAnswer
import game.rpc.proto.GamePushPlayerAsk
import game.rpc.proto.GameAdminGrantSlgItemsAnswer
import game.rpc.proto.GameAdminGrantSlgItemsAsk
import game.rpc.proto.GameSlgBattleSettleAnswer
import game.rpc.proto.GameSlgBattleSettleAsk
import game.rpc.proto.GameSlgCityPlunderedAnswer
import game.rpc.proto.GameSlgCityPlunderedAsk
import game.rpc.proto.GameSlgGuildHelpAppliedAnswer
import game.rpc.proto.GameSlgGuildHelpAppliedAsk
import game.rpc.proto.GameSlgKvkForceReturnAnswer
import game.rpc.proto.GameSlgKvkForceReturnAsk
import game.rpc.proto.GameSlgTroopReturnAnswer
import game.rpc.proto.GameSlgTroopReturnAsk
import game.rpc.proto.GomokuRoomPlayerOfflineAsk
import game.rpc.proto.GomokuRoomPlayerReconnectAsk
import game.rpc.proto.MjRoomPlayerOfflineAsk
import game.rpc.proto.MjRoomPlayerReconnectAsk
import game.rpc.proto.MobaRoomPlayerOfflineAsk
import game.rpc.proto.MobaRoomPlayerReconnectAsk
import game.rpc.proto.PlayerClientMsgAsk
import game.rpc.proto.PlayerHeartbeatAsk
import game.rpc.proto.PlayerLoginAnswer
import game.rpc.proto.PlayerLoginAsk
import game.rpc.proto.PlayerLogoutAnswer
import game.rpc.proto.PlayerLogoutAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：PlayerActor 生命周期、资产串行修改与全 Protobuf 邮箱投递管理器。
 */
object PlayerActorManager : IService {
    private val playerDailyResetManager: PlayerDailyResetManager
        get() = SingletonFactory.getInst(PlayerDailyResetManager::class.java)

    private val playerSaveManager: PlayerSaveManager
        get() = SingletonFactory.getInst(PlayerSaveManager::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val playerSyncManager: PlayerSyncManager
        get() = SingletonFactory.getInst(PlayerSyncManager::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val playerOnlineService: PlayerOnlineService
        get() = SingletonFactory.getInst(PlayerOnlineService::class.java)

    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    /*
     功能：使用 Protobuf 触发玩家登录上线。
     */
    suspend fun callPlayerActorLogin(playerId: Long, request: PlayerLoginAsk): PlayerLoginAnswer {
        return actorManagerService.callProto(PlayerActorId(playerId), request)
            ?: PlayerLoginAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：使用 Protobuf 触发玩家登出下线。
     */
    suspend fun callPlayerActorLogout(playerId: Long, request: PlayerLogoutAsk): PlayerLogoutAnswer {
        return actorManagerService.callProto(PlayerActorId(playerId), request)
            ?: PlayerLogoutAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：使用 Protobuf 异步投递客户端上行消息至 PlayerActor。
     */
    fun postPlayerActorClientMsg(playerId: Long, request: PlayerClientMsgAsk): Boolean {
        return actorManagerService.postProto(PlayerActorId(playerId), request) != null
    }

    /*
     功能：使用 Protobuf 异步投递玩家心跳至 PlayerActor。
     */
    fun postPlayerActorHeartbeat(playerId: Long): Boolean {
        return actorManagerService.postProto(PlayerActorId(playerId), PlayerHeartbeatAsk.getDefaultInstance()) != null
    }

    /*
     功能：直接透传 GamePushPlayerAsk Protobuf 向指定在线玩家推送消息。
     */
    fun postPlayerActorPush(request: GamePushPlayerAsk): GamePushPlayerAnswer {
        val ok = actorManagerService.postProto(PlayerActorId(request.playerId), request) != null
        return GamePushPlayerAnswer.newBuilder().setOk(ok).build()
    }

    /*
     功能：按 Room 聚合列表向本 Game 多名在线玩家批量投递同一客户端下行消息（捕鱼 20Hz 广播优化）。
     */
    fun postPlayerActorBatchPush(request: GameBatchPushAsk): GameBatchPushAnswer {
        // 1. 遍历目标玩家列表，逐个向在线 PlayerActor 投递下行推送消息
        var deliveredCount = 0
        for (playerId in request.playerIdsList) {
            val pushAsk = GamePushPlayerAsk.newBuilder()
                .setPlayerId(playerId)
                .setMsgId(request.msgId)
                .setBody(request.body)
                .build()
            if (actorManagerService.postProto(PlayerActorId(playerId), pushAsk) != null) {
                deliveredCount++
            }
        }
        // 2. 返回实际投递成功的在线玩家数量
        return GameBatchPushAnswer.newBuilder().setDeliveredCount(deliveredCount).build()
    }

    /*
     功能：使用 Protobuf 向本 Game 全部在线玩家广播消息。
     */
    fun postAllPlayerActorBroadcast(request: GameBroadcastAsk): GameBroadcastAnswer {
        val pushReq = GamePushPlayerAsk.newBuilder()
            .setMsgId(request.msgId)
            .setBody(request.body)
            .build()
        val count = actorManagerService.broadcastProto<PlayerActorId, GamePushPlayerAsk>(pushReq)
        return GameBroadcastAnswer.newBuilder().setDeliveredCount(count).build()
    }

    /*
     功能：直接透传 GameGomokuMatchSuccessAsk Protobuf 绑定五子棋对局房间。
     */
    suspend fun callPlayerActorGomokuMatchSuccess(request: GameGomokuMatchSuccessAsk): GameGomokuMatchSuccessAnswer {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
            ?: GameGomokuMatchSuccessAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：尝试向在线 PlayerActor 投递五子棋对局结算 Protobuf（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorGomokuGameSettle(request: GameGomokuSettleAsk): GameGomokuSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：尝试向在线 PlayerActor 投递公会变更 Protobuf（返回是否成功投递）。
     */
    fun postPlayerActorGuildChanged(request: GameGuildChangedAsk): Boolean {
        return actorManagerService.postProto(PlayerActorId(request.playerId), request) != null
    }

    /*
     功能：向在线卖家 PlayerActor 投递拍卖成交自动到账通知（不在线时返回 ok=false 交由登录补偿）。
     */
    suspend fun callPlayerActorAuctionSellerPayout(request: GameAuctionSellerPayoutAsk): GameAuctionSellerPayoutAnswer {
        return actorManagerService.callProto(PlayerActorId(request.sellerPlayerId), request)
            ?: GameAuctionSellerPayoutAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：透传 GameDdzMatchSuccessAsk 绑定斗地主房间。
     */
    suspend fun callPlayerActorDdzMatchSuccess(request: GameDdzMatchSuccessAsk): GameDdzMatchSuccessAnswer {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
            ?: GameDdzMatchSuccessAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：尝试向在线 PlayerActor 投递斗地主终局两阶段结算（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorDdzGameSettle(request: GameDdzSettleAsk): GameDdzSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：透传 GameMjMatchSuccessAsk 绑定麻将房间。
     */
    suspend fun callPlayerActorMjMatchSuccess(request: GameMjMatchSuccessAsk): GameMjMatchSuccessAnswer {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
            ?: GameMjMatchSuccessAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：尝试向在线 PlayerActor 投递麻将终局两阶段结算（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorMjGameSettle(request: GameMjSettleAsk): GameMjSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：尝试向在线 PlayerActor 投递捕鱼批量收益入账通知（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorFishRewardBatch(request: GameFishRewardBatchAsk): GameFishRewardBatchAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：尝试向在线 PlayerActor 投递捕鱼离座退弹与收益结清通知（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorFishSeatLeaveSettle(request: GameFishSeatLeaveSettleAsk): GameFishSeatLeaveSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：透传 GameMobaMatchSuccessAsk 绑定英雄峡谷房间。
     */
    suspend fun callPlayerActorMobaMatchSuccess(request: GameMobaMatchSuccessAsk): GameMobaMatchSuccessAnswer {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
            ?: GameMobaMatchSuccessAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：尝试向在线 PlayerActor 投递英雄峡谷终局结算（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorMobaGameSettle(request: GameMobaSettleAsk): GameMobaSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：向在线目标好友投递 5v5 约战邀请弹窗推送。
     */
    fun postPlayerActorMobaCustomInvite(request: GameMobaInvitePushAsk): GameMobaInvitePushAnswer {
        val ok = actorManagerService.postProto(PlayerActorId(request.targetPlayerId), request) != null
        return GameMobaInvitePushAnswer.newBuilder().setOk(ok).build()
    }

    /*
     功能：向在线玩家投递约战备战厅离开/被踢通知。
     */
    fun postPlayerActorMobaCustomLobbyLeft(request: GameMobaCustomLobbyLeftAsk): GameMobaCustomLobbyLeftAnswer {
        val ok = actorManagerService.postProto(PlayerActorId(request.playerId), request) != null
        return GameMobaCustomLobbyLeftAnswer.newBuilder().setOk(ok).build()
    }

    /*
     功能：透传 GameBallMatchSuccessAsk 绑定球球大作战房间。
     */
    suspend fun callPlayerActorBallMatchSuccess(request: GameBallMatchSuccessAsk): GameBallMatchSuccessAnswer {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
            ?: GameBallMatchSuccessAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：尝试向在线 PlayerActor 投递球球大作战终局结算（不在线返回 null，由 Room 走系统邮件补发）。
     */
    suspend fun callPlayerActorBallGameSettle(request: GameBallSettleAsk): GameBallSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：尝试向在线 PlayerActor 投递 SLG 部队归城回写（不在线返回 null 由离线兜底落库）。
     */
    suspend fun callPlayerActorSlgTroopReturn(request: GameSlgTroopReturnAsk): GameSlgTroopReturnAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：尝试向在线 PlayerActor 投递 SLG 实时战斗结算（不在线返回 null 由离线兜底落库）。
     */
    suspend fun callPlayerActorSlgBattleSettle(request: GameSlgBattleSettleAsk): GameSlgBattleSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：尝试向在线 PlayerActor 投递 SLG 主城被掠夺与燃烧通知。
     */
    suspend fun callPlayerActorSlgCityPlundered(request: GameSlgCityPlunderedAsk): GameSlgCityPlunderedAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.defenderPlayerId), request)
    }

    /*
     功能：尝试向在线 PlayerActor 投递 SLG 盟友帮助减时通知。
     */
    suspend fun callPlayerActorSlgGuildHelpApplied(request: GameSlgGuildHelpAppliedAsk): GameSlgGuildHelpAppliedAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：尝试向在线 PlayerActor 投递 SLG 跨服 KvK 结算强制返乡通知。
     */
    suspend fun callPlayerActorSlgKvkForceReturn(request: GameSlgKvkForceReturnAsk): GameSlgKvkForceReturnAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：尝试向在线 PlayerActor 投递运维发放 SLG 道具请求。
     */
    suspend fun callPlayerActorAdminGrantSlgItems(request: GameAdminGrantSlgItemsAsk): GameAdminGrantSlgItemsAnswer? {
        return actorManagerService.callProto(PlayerActorId(request.playerId), request)
    }

    /*
     功能：加载或创建角色，绑定会话并检查是否需要恢复未结束的对局。
     */
    suspend fun handleLogin(
        actor: PlayerActor,
        req: PlayerLoginAsk,
        spawning: Boolean,
    ) {
        // 1. 加载或首次创建玩家主档、初始化 Actor 状态并启动周期脏存盘
        val playerId = actor.actorId.playerId
        val now = GameClock.now()
        if (spawning || !actor.hasState()) {
            val storedPlayer = Db.dbPlayer.findOne(playerId)
            val player = storedPlayer?.copy(lastLoginAt = now) ?: DbPlayer(
                _id = playerId,
                accountId = req.accountId,
                sectorId = req.sectorId,
                currentMapId = req.sectorId,
                nickname = req.loginName,
                score = PlayerConfigModule.initScore,
                items = DbPlayer.defaultItems(PlayerConfigModule.initBeans),
                createdAt = now,
                lastLoginAt = now,
            )
            actor.state = PlayerActorState(Player(dbPlayer = player, sessionId = req.sessionId))
            if (storedPlayer == null) {
                playerSaveManager.saveChangedProfile(actor.state.player)
                mailService.sendWelcomeMailForNewPlayer(playerId)
            }
            playerSaveManager.scheduleProfileSave(actor)
        } else {
            // 已在线的档案可能尚未存盘，重复进入区服时继续使用 Actor 内的最新值。
            actor.state.player.dbPlayer = actor.state.player.dbPlayer.copy(lastLoginAt = now)
            actor.state.player.sessionId = req.sessionId
        }
        val state = actor.state.player
        val selfGameId = NodeContext.selfNodeIdValue

        // 2. 写入在线状态、同步排行榜并向 Center 上报上线以恢复公会与在局信息
        playerOnlineService.setPlayerOnline(state.dbPlayer._id, selfGameId)
        rankService.syncPlayerRank(state.dbPlayer)

        var inRoom = false
        var roomId = 0L
        var roomNodeId: NodeId? = null
        var activeGameType = GameType.GameUnknown

        val onlineResp = Cluster.callCenter { stub ->
            stub.playerOnline(
                CenterPlayerOnlineAsk.newBuilder()
                    .setBrief(state.dbPlayer.toBrief(online = true))
                    .setGameNodeId(selfGameId)
                    .build(),
            )
        }
        if (onlineResp != null) {
            if (onlineResp.guildId != state.dbPlayer.guildId || onlineResp.guildName != state.dbPlayer.guildName) {
                state.dbPlayer = state.dbPlayer.copy(
                    guildId = onlineResp.guildId,
                    guildName = onlineResp.guildName,
                )
            }
            if (onlineResp.inRoom && onlineResp.roomId != 0L && onlineResp.roomNodeId > 0) {
                inRoom = true
                roomId = onlineResp.roomId
                roomNodeId = NodeId(onlineResp.roomNodeId)
                activeGameType = if (onlineResp.gameType != GameType.GameUnknown) {
                    onlineResp.gameType
                } else {
                    GameType.GameGomoku
                }
                state.roomId = roomId
                state.roomNodeId = roomNodeId
                state.activeGameType = activeGameType
                state.matchingGameType = GameType.GameUnknown
                state.matchingTierId = 0
            }
        }

        // 3. 执行登录态跨天同步并下发登录成功与登录完成推送
        playerDailyResetManager.synchronize(state, login = true)
        val brief = state.dbPlayer.toBrief(online = true)
        playerSyncManager.postToClient(
            state,
            PlayerLoginResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setPlayer(brief)
                .setSectorId(state.dbPlayer.sectorId)
                .setServerTime(GameClock.nowMillis())
                .build(),
        )
        playerSyncManager.postToClient(
            state,
            PlayerLoginFinishPush.newBuilder()
                .setPlayerId(state.dbPlayer._id)
                .setInRoom(inRoom)
                .setRoomId(roomId)
                .setGameType(activeGameType)
                .build(),
        )

        // 4. 若存在未结束对局，按玩法向对应房间节点发起断线重连恢复，失败则清理残余房间绑定
        if (inRoom && roomNodeId != null) {
            val reconnectOk = when (activeGameType) {
                GameType.GameDdz -> {
                    val reconnectResp = Cluster.callDdzRoom(roomNodeId) { stub ->
                        stub.playerReconnect(
                            DdzRoomPlayerReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(state.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    reconnectResp != null && reconnectResp.ok
                }
                GameType.GameMahjong -> {
                    val reconnectResp = Cluster.callMjRoom(roomNodeId) { stub ->
                        stub.playerReconnect(
                            MjRoomPlayerReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(state.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    reconnectResp != null && reconnectResp.ok
                }
                GameType.GameFishing -> {
                    val reconnectResp = Cluster.callFishScene(roomNodeId) { stub ->
                        stub.playerReconnect(
                            FishRoomPlayerReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(state.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    if (reconnectResp != null && reconnectResp.ok) {
                        state.fishSeat = reconnectResp.seat
                        state.fishEscrowBullets = reconnectResp.seatBullets
                        true
                    } else {
                        false
                    }
                }
                GameType.GameMoba -> {
                    val reconnectResp = Cluster.callMobaRoom(roomNodeId) { stub ->
                        stub.playerReconnect(
                            MobaRoomPlayerReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(state.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    reconnectResp != null && reconnectResp.ok
                }
                GameType.GameBall -> {
                    val reconnectResp = Cluster.callBallRoom(roomNodeId) { stub ->
                        stub.playerReconnect(
                            BallRoomReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(state.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    reconnectResp != null && reconnectResp.ok
                }
                else -> {
                    val reconnectResp = Cluster.callGomokuRoom(roomNodeId) { stub ->
                        stub.playerReconnect(
                            GomokuRoomPlayerReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(state.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    reconnectResp != null && reconnectResp.ok
                }
            }
            if (!reconnectOk) {
                state.roomId = null
                state.roomNodeId = null
                state.activeGameType = GameType.GameUnknown
            }
        }
        logger.info { "PlayerActor 登录完成: playerId=${state.dbPlayer._id}, inRoom=$inRoom, gameType=$activeGameType, roomId=$roomId" }
    }

    /*
     功能：通知相关节点玩家离线，处理退队退款并强制保存最终主档。
     */
    suspend fun handleLogout(actor: PlayerActor) {
        // 1. 校验 Actor 状态并通知 Center 标记玩家下线
        if (!actor.hasState()) {
            actor.close()
            return
        }
        val state = actor.state.player
        val playerId = state.dbPlayer._id
        val selfGameId = NodeContext.selfNodeIdValue

        //通知中心服，玩家下线了
        val offlineResp = Cluster.callCenter { stub ->
            stub.playerOffline(
                CenterPlayerOfflineAsk.newBuilder()
                    .setPlayerId(playerId)
                    .setGameNodeId(selfGameId)
                    .build(),
            )
        }

        // 2. 处理退队退款（五子棋/MOBA/球球匹配预扣豆与增益道具返还）并重置排队态
        // 如果之前正在五子棋匹配，退还五子棋预扣的 50 豆（斗地主与麻将匹配不预扣豆）
        if (offlineResp != null && offlineResp.removedFromGomokuMatch) {
            state.dbPlayer = state.dbPlayer.withBeans(state.dbPlayer.beans + GomokuConfigModule.matchEntryFee)
            rankService.syncPlayerRank(state.dbPlayer)
            logger.info { "玩家下线时自动退出五子棋匹配队列并退还 ${GomokuConfigModule.matchEntryFee} 豆: playerId=$playerId" }
        }
        if (offlineResp != null && offlineResp.removedFromMobaMatch && offlineResp.mobaMatchRefundBeans > 0L) {
            state.dbPlayer = state.dbPlayer.withBeans(state.dbPlayer.beans + offlineResp.mobaMatchRefundBeans)
            rankService.syncPlayerRank(state.dbPlayer)
            logger.info { "玩家下线时自动退出英雄峡谷 5v5 匹配并退还 ${offlineResp.mobaMatchRefundBeans} 豆: playerId=$playerId" }
        }
        if (offlineResp != null && offlineResp.removedFromBallMatch) {
            if (offlineResp.ballMatchRefundBeans > 0L) {
                state.dbPlayer = state.dbPlayer.withBeans(state.dbPlayer.beans + offlineResp.ballMatchRefundBeans)
                rankService.syncPlayerRank(state.dbPlayer)
            }
            if (offlineResp.ballMatchRefundBoost > 0) {
                itemService.restorePendingBallBoost(state, offlineResp.ballMatchRefundBoost)
            }
            logger.info {
                "玩家下线时自动退出球球大作战匹配并退还 ${offlineResp.ballMatchRefundBeans} 豆 / boost=${offlineResp.ballMatchRefundBoost}: playerId=$playerId"
            }
        }
        state.matchingGameType = GameType.GameUnknown
        state.matchingTierId = 0

        // 3. 若仍在对局房间中，按玩法通知对应房间节点切换为离线/托管状态
        // 如果之前在房间中，按玩法通知对应房间服务标记离线
        val activeRoomId = state.roomId
        val activeRoomNode = state.roomNodeId
        if (activeRoomId != null && activeRoomNode != null) {
            when (state.activeGameType) {
                GameType.GameDdz -> {
                    Cluster.postDdzRoom(activeRoomNode) { stub ->
                        stub.playerOffline(
                            DdzRoomPlayerOfflineAsk.newBuilder()
                                .setRoomId(activeRoomId)
                                .setPlayerId(playerId)
                                .build(),
                        )
                    }
                }
                GameType.GameMahjong -> {
                    Cluster.postMjRoom(activeRoomNode) { stub ->
                        stub.playerOffline(
                            MjRoomPlayerOfflineAsk.newBuilder()
                                .setRoomId(activeRoomId)
                                .setPlayerId(playerId)
                                .build(),
                        )
                    }
                }
                GameType.GameFishing -> {
                    Cluster.postFishScene(activeRoomNode) { stub ->
                        stub.playerOffline(
                            FishRoomPlayerOfflineAsk.newBuilder()
                                .setRoomId(activeRoomId)
                                .setPlayerId(playerId)
                                .build(),
                        )
                    }
                }
                GameType.GameMoba -> {
                    Cluster.postMobaRoom(activeRoomNode) { stub ->
                        stub.playerOffline(
                            MobaRoomPlayerOfflineAsk.newBuilder()
                                .setRoomId(activeRoomId)
                                .setPlayerId(playerId)
                                .build(),
                        )
                    }
                }
                GameType.GameBall -> {
                    Cluster.postBallRoom(activeRoomNode) { stub ->
                        stub.playerDisconnect(
                            BallRoomDisconnectAsk.newBuilder()
                                .setRoomId(activeRoomId)
                                .setPlayerId(playerId)
                                .build(),
                        )
                    }
                }
                else -> {
                    Cluster.postGomokuRoom(activeRoomNode) { stub ->
                        stub.playerOffline(
                            GomokuRoomPlayerOfflineAsk.newBuilder()
                                .setRoomId(activeRoomId)
                                .setPlayerId(playerId)
                                .build(),
                        )
                    }
                }
            }
        }

        // 4. 注销 SLG 视口订阅、强制保存玩家档案、清理在线索引并关闭 Actor
        // 注销 SLG 大地图视口订阅（部队仍在 SLG 节点持续持久化运行）
        slgService.onPlayerLogout(state)

        //db落库
        val saved = playerSaveManager.saveProfileOnLogout(state)

        //在线状态移除
        playerOnlineService.removePlayerOnline(playerId)

        //玩家actor移除
        actor.close()

        if (saved) {
            logger.info { "PlayerActor 下线保存完成: playerId=$playerId" }
        } else {
            logger.error { "PlayerActor 下线保存失败，已释放玩家状态: playerId=$playerId" }
        }
    }

}
