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
    suspend fun callPlayerActorLogin(playerId: Long, playerLoginAsk: PlayerLoginAsk): PlayerLoginAnswer {
        return actorManagerService.callProto(PlayerActorId(playerId), playerLoginAsk)
            ?: PlayerLoginAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：使用 Protobuf 触发玩家登出下线。
     */
    suspend fun callPlayerActorLogout(playerId: Long, playerLogoutAsk: PlayerLogoutAsk): PlayerLogoutAnswer {
        return actorManagerService.callProto(PlayerActorId(playerId), playerLogoutAsk)
            ?: PlayerLogoutAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：使用 Protobuf 异步投递客户端上行消息至 PlayerActor。
     */
    fun postPlayerActorClientMsg(playerId: Long, playerClientMsgAsk: PlayerClientMsgAsk): Boolean {
        return actorManagerService.postProto(PlayerActorId(playerId), playerClientMsgAsk) != null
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
    fun postPlayerActorPush(gamePushPlayerAsk: GamePushPlayerAsk): GamePushPlayerAnswer {
        val ok = actorManagerService.postProto(PlayerActorId(gamePushPlayerAsk.playerId), gamePushPlayerAsk) != null
        return GamePushPlayerAnswer.newBuilder().setOk(ok).build()
    }

    /*
     功能：按 Room 聚合列表向本 Game 多名在线玩家批量投递同一客户端下行消息（捕鱼 20Hz 广播优化）。
     */
    fun postPlayerActorBatchPush(gameBatchPushAsk: GameBatchPushAsk): GameBatchPushAnswer {
        // 1. 遍历目标玩家列表，逐个向在线 PlayerActor 投递下行推送消息
        var deliveredCount = 0
        for (playerId in gameBatchPushAsk.playerIdsList) {
            val gamePushPlayerAsk = GamePushPlayerAsk.newBuilder()
                .setPlayerId(playerId)
                .setMsgId(gameBatchPushAsk.msgId)
                .setBody(gameBatchPushAsk.body)
                .build()
            if (actorManagerService.postProto(PlayerActorId(playerId), gamePushPlayerAsk) != null) {
                deliveredCount++
            }
        }
        // 2. 返回实际投递成功的在线玩家数量
        return GameBatchPushAnswer.newBuilder().setDeliveredCount(deliveredCount).build()
    }

    /*
     功能：使用 Protobuf 向本 Game 全部在线玩家广播消息。
     */
    fun postAllPlayerActorBroadcast(gameBroadcastAsk: GameBroadcastAsk): GameBroadcastAnswer {
        val gamePushPlayerAsk = GamePushPlayerAsk.newBuilder()
            .setMsgId(gameBroadcastAsk.msgId)
            .setBody(gameBroadcastAsk.body)
            .build()
        val count = actorManagerService.broadcastProto<PlayerActorId, GamePushPlayerAsk>(gamePushPlayerAsk)
        return GameBroadcastAnswer.newBuilder().setDeliveredCount(count).build()
    }

    /*
     功能：直接透传 GameGomokuMatchSuccessAsk Protobuf 绑定五子棋对局房间。
     */
    suspend fun callPlayerActorGomokuMatchSuccess(gameGomokuMatchSuccessAsk: GameGomokuMatchSuccessAsk): GameGomokuMatchSuccessAnswer {
        return actorManagerService.callProto(PlayerActorId(gameGomokuMatchSuccessAsk.playerId), gameGomokuMatchSuccessAsk)
            ?: GameGomokuMatchSuccessAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：尝试向在线 PlayerActor 投递五子棋对局结算 Protobuf（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorGomokuGameSettle(gameGomokuSettleAsk: GameGomokuSettleAsk): GameGomokuSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameGomokuSettleAsk.playerId), gameGomokuSettleAsk)
    }

    /*
     功能：尝试向在线 PlayerActor 投递公会变更 Protobuf（返回是否成功投递）。
     */
    fun postPlayerActorGuildChanged(gameGuildChangedAsk: GameGuildChangedAsk): Boolean {
        return actorManagerService.postProto(PlayerActorId(gameGuildChangedAsk.playerId), gameGuildChangedAsk) != null
    }

    /*
     功能：向在线卖家 PlayerActor 投递拍卖成交自动到账通知（不在线时返回 ok=false 交由登录补偿）。
     */
    suspend fun callPlayerActorAuctionSellerPayout(gameAuctionSellerPayoutAsk: GameAuctionSellerPayoutAsk): GameAuctionSellerPayoutAnswer {
        return actorManagerService.callProto(PlayerActorId(gameAuctionSellerPayoutAsk.sellerPlayerId), gameAuctionSellerPayoutAsk)
            ?: GameAuctionSellerPayoutAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：透传 GameDdzMatchSuccessAsk 绑定斗地主房间。
     */
    suspend fun callPlayerActorDdzMatchSuccess(gameDdzMatchSuccessAsk: GameDdzMatchSuccessAsk): GameDdzMatchSuccessAnswer {
        return actorManagerService.callProto(PlayerActorId(gameDdzMatchSuccessAsk.playerId), gameDdzMatchSuccessAsk)
            ?: GameDdzMatchSuccessAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：尝试向在线 PlayerActor 投递斗地主终局两阶段结算（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorDdzGameSettle(gameDdzSettleAsk: GameDdzSettleAsk): GameDdzSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameDdzSettleAsk.playerId), gameDdzSettleAsk)
    }

    /*
     功能：透传 GameMjMatchSuccessAsk 绑定麻将房间。
     */
    suspend fun callPlayerActorMjMatchSuccess(gameMjMatchSuccessAsk: GameMjMatchSuccessAsk): GameMjMatchSuccessAnswer {
        return actorManagerService.callProto(PlayerActorId(gameMjMatchSuccessAsk.playerId), gameMjMatchSuccessAsk)
            ?: GameMjMatchSuccessAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：尝试向在线 PlayerActor 投递麻将终局两阶段结算（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorMjGameSettle(gameMjSettleAsk: GameMjSettleAsk): GameMjSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameMjSettleAsk.playerId), gameMjSettleAsk)
    }

    /*
     功能：尝试向在线 PlayerActor 投递捕鱼批量收益入账通知（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorFishRewardBatch(gameFishRewardBatchAsk: GameFishRewardBatchAsk): GameFishRewardBatchAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameFishRewardBatchAsk.playerId), gameFishRewardBatchAsk)
    }

    /*
     功能：尝试向在线 PlayerActor 投递捕鱼离座退弹与收益结清通知（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorFishSeatLeaveSettle(gameFishSeatLeaveSettleAsk: GameFishSeatLeaveSettleAsk): GameFishSeatLeaveSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameFishSeatLeaveSettleAsk.playerId), gameFishSeatLeaveSettleAsk)
    }

    /*
     功能：透传 GameMobaMatchSuccessAsk 绑定英雄峡谷房间。
     */
    suspend fun callPlayerActorMobaMatchSuccess(gameMobaMatchSuccessAsk: GameMobaMatchSuccessAsk): GameMobaMatchSuccessAnswer {
        return actorManagerService.callProto(PlayerActorId(gameMobaMatchSuccessAsk.playerId), gameMobaMatchSuccessAsk)
            ?: GameMobaMatchSuccessAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：尝试向在线 PlayerActor 投递英雄峡谷终局结算（不在线时返回 null 交由离线兜底）。
     */
    suspend fun callPlayerActorMobaGameSettle(gameMobaSettleAsk: GameMobaSettleAsk): GameMobaSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameMobaSettleAsk.playerId), gameMobaSettleAsk)
    }

    /*
     功能：向在线目标好友投递 5v5 约战邀请弹窗推送。
     */
    fun postPlayerActorMobaCustomInvite(gameMobaInvitePushAsk: GameMobaInvitePushAsk): GameMobaInvitePushAnswer {
        val ok = actorManagerService.postProto(PlayerActorId(gameMobaInvitePushAsk.targetPlayerId), gameMobaInvitePushAsk) != null
        return GameMobaInvitePushAnswer.newBuilder().setOk(ok).build()
    }

    /*
     功能：向在线玩家投递约战备战厅离开/被踢通知。
     */
    fun postPlayerActorMobaCustomLobbyLeft(gameMobaCustomLobbyLeftAsk: GameMobaCustomLobbyLeftAsk): GameMobaCustomLobbyLeftAnswer {
        val ok = actorManagerService.postProto(PlayerActorId(gameMobaCustomLobbyLeftAsk.playerId), gameMobaCustomLobbyLeftAsk) != null
        return GameMobaCustomLobbyLeftAnswer.newBuilder().setOk(ok).build()
    }

    /*
     功能：透传 GameBallMatchSuccessAsk 绑定球球大作战房间。
     */
    suspend fun callPlayerActorBallMatchSuccess(gameBallMatchSuccessAsk: GameBallMatchSuccessAsk): GameBallMatchSuccessAnswer {
        return actorManagerService.callProto(PlayerActorId(gameBallMatchSuccessAsk.playerId), gameBallMatchSuccessAsk)
            ?: GameBallMatchSuccessAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：尝试向在线 PlayerActor 投递球球大作战终局结算（不在线返回 null，由 Room 走系统邮件补发）。
     */
    suspend fun callPlayerActorBallGameSettle(gameBallSettleAsk: GameBallSettleAsk): GameBallSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameBallSettleAsk.playerId), gameBallSettleAsk)
    }

    /*
     功能：尝试向在线 PlayerActor 投递 SLG 部队归城回写（不在线返回 null 由离线兜底落库）。
     */
    suspend fun callPlayerActorSlgTroopReturn(gameSlgTroopReturnAsk: GameSlgTroopReturnAsk): GameSlgTroopReturnAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameSlgTroopReturnAsk.playerId), gameSlgTroopReturnAsk)
    }

    /*
     功能：尝试向在线 PlayerActor 投递 SLG 实时战斗结算（不在线返回 null 由离线兜底落库）。
     */
    suspend fun callPlayerActorSlgBattleSettle(gameSlgBattleSettleAsk: GameSlgBattleSettleAsk): GameSlgBattleSettleAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameSlgBattleSettleAsk.playerId), gameSlgBattleSettleAsk)
    }

    /*
     功能：尝试向在线 PlayerActor 投递 SLG 主城被掠夺与燃烧通知。
     */
    suspend fun callPlayerActorSlgCityPlundered(gameSlgCityPlunderedAsk: GameSlgCityPlunderedAsk): GameSlgCityPlunderedAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameSlgCityPlunderedAsk.defenderPlayerId), gameSlgCityPlunderedAsk)
    }

    /*
     功能：尝试向在线 PlayerActor 投递 SLG 盟友帮助减时通知。
     */
    suspend fun callPlayerActorSlgGuildHelpApplied(gameSlgGuildHelpAppliedAsk: GameSlgGuildHelpAppliedAsk): GameSlgGuildHelpAppliedAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameSlgGuildHelpAppliedAsk.playerId), gameSlgGuildHelpAppliedAsk)
    }

    /*
     功能：尝试向在线 PlayerActor 投递 SLG 跨服 KvK 结算强制返乡通知。
     */
    suspend fun callPlayerActorSlgKvkForceReturn(gameSlgKvkForceReturnAsk: GameSlgKvkForceReturnAsk): GameSlgKvkForceReturnAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameSlgKvkForceReturnAsk.playerId), gameSlgKvkForceReturnAsk)
    }

    /*
     功能：尝试向在线 PlayerActor 投递运维发放 SLG 道具请求。
     */
    suspend fun callPlayerActorAdminGrantSlgItems(gameAdminGrantSlgItemsAsk: GameAdminGrantSlgItemsAsk): GameAdminGrantSlgItemsAnswer? {
        return actorManagerService.callProto(PlayerActorId(gameAdminGrantSlgItemsAsk.playerId), gameAdminGrantSlgItemsAsk)
    }

    /*
     功能：加载或创建角色，绑定会话并检查是否需要恢复未结束的对局。
     */
    suspend fun handleLogin(
        playerActor: PlayerActor,
        playerLoginAsk: PlayerLoginAsk,
        spawning: Boolean,
    ) {
        // 1. 加载或首次创建玩家主档、初始化 Actor 状态并启动周期脏存盘
        val playerId = playerActor.actorId.playerId
        val now = GameClock.now()
        if (spawning || !playerActor.hasState()) {
            val storedPlayer = Db.dbPlayer.findOne(playerId)
            val dbPlayer = storedPlayer?.copy(lastLoginAt = now) ?: DbPlayer(
                _id = playerId,
                accountId = playerLoginAsk.accountId,
                sectorId = playerLoginAsk.sectorId,
                currentMapId = playerLoginAsk.sectorId,
                nickname = playerLoginAsk.loginName,
                score = PlayerConfigModule.initScore,
                items = DbPlayer.defaultItems(PlayerConfigModule.initBeans),
                createdAt = now,
                lastLoginAt = now,
            )
            playerActor.state = PlayerActorState(dbPlayer = dbPlayer, sessionId = playerLoginAsk.sessionId)
            if (storedPlayer == null) {
                playerSaveManager.saveChangedProfile(playerActor.state)
                mailService.sendWelcomeMailForNewPlayer(playerId)
            }
            playerSaveManager.scheduleProfileSave(playerActor)
        } else {
            // 已在线的档案可能尚未存盘，重复进入区服时继续使用 Actor 内的最新值。
            playerActor.state.dbPlayer = playerActor.state.dbPlayer.copy(lastLoginAt = now)
            playerActor.state.sessionId = playerLoginAsk.sessionId
        }
        val playerActorState = playerActor.state
        val selfGameId = NodeContext.selfNodeIdValue

        // 2. 写入在线状态、同步排行榜并向 Center 上报上线以恢复公会与在局信息
        playerOnlineService.setPlayerOnline(playerActorState.dbPlayer._id, selfGameId)
        rankService.syncPlayerRank(playerActorState.dbPlayer)

        var inRoom = false
        var roomId = 0L
        var roomNodeId: NodeId? = null
        var activeGameType = GameType.GameUnknown

        val centerPlayerOnlineAnswer = Cluster.callCenter { stub ->
            stub.playerOnline(
                CenterPlayerOnlineAsk.newBuilder()
                    .setBrief(playerActorState.dbPlayer.toBrief(online = true))
                    .setGameNodeId(selfGameId)
                    .build(),
            )
        }
        if (centerPlayerOnlineAnswer != null) {
            if (centerPlayerOnlineAnswer.guildId != playerActorState.dbPlayer.guildId || centerPlayerOnlineAnswer.guildName != playerActorState.dbPlayer.guildName) {
                playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                    guildId = centerPlayerOnlineAnswer.guildId,
                    guildName = centerPlayerOnlineAnswer.guildName,
                )
            }
            if (centerPlayerOnlineAnswer.inRoom && centerPlayerOnlineAnswer.roomId != 0L && centerPlayerOnlineAnswer.roomNodeId > 0) {
                inRoom = true
                roomId = centerPlayerOnlineAnswer.roomId
                roomNodeId = NodeId(centerPlayerOnlineAnswer.roomNodeId)
                activeGameType = if (centerPlayerOnlineAnswer.gameType != GameType.GameUnknown) {
                    centerPlayerOnlineAnswer.gameType
                } else {
                    GameType.GameGomoku
                }
                playerActorState.roomId = roomId
                playerActorState.roomNodeId = roomNodeId
                playerActorState.activeGameType = activeGameType
                playerActorState.matchingGameType = GameType.GameUnknown
                playerActorState.matchingTierId = 0
            }
        }

        // 3. 执行登录态跨天同步并下发登录成功与登录完成推送
        playerDailyResetManager.synchronize(playerActorState, login = true)
        val brief = playerActorState.dbPlayer.toBrief(online = true)
        playerSyncManager.postToClient(
            playerActorState,
            PlayerLoginResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setPlayer(brief)
                .setSectorId(playerActorState.dbPlayer.sectorId)
                .setServerTime(GameClock.nowMillis())
                .build(),
        )
        playerSyncManager.postToClient(
            playerActorState,
            PlayerLoginFinishPush.newBuilder()
                .setPlayerId(playerActorState.dbPlayer._id)
                .setInRoom(inRoom)
                .setRoomId(roomId)
                .setGameType(activeGameType)
                .build(),
        )

        // 4. 若存在未结束对局，按玩法向对应房间节点发起断线重连恢复，失败则清理残余房间绑定
        if (inRoom && roomNodeId != null) {
            val reconnectOk = when (activeGameType) {
                GameType.GameDdz -> {
                    val ddzRoomPlayerReconnectAnswer = Cluster.callDdzRoom(roomNodeId) { stub ->
                        stub.playerReconnect(
                            DdzRoomPlayerReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(playerActorState.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    ddzRoomPlayerReconnectAnswer != null && ddzRoomPlayerReconnectAnswer.ok
                }
                GameType.GameMahjong -> {
                    val mjRoomPlayerReconnectAnswer = Cluster.callMjRoom(roomNodeId) { stub ->
                        stub.playerReconnect(
                            MjRoomPlayerReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(playerActorState.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    mjRoomPlayerReconnectAnswer != null && mjRoomPlayerReconnectAnswer.ok
                }
                GameType.GameFishing -> {
                    val fishRoomPlayerReconnectAnswer = Cluster.callFishScene(roomNodeId) { stub ->
                        stub.playerReconnect(
                            FishRoomPlayerReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(playerActorState.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    if (fishRoomPlayerReconnectAnswer != null && fishRoomPlayerReconnectAnswer.ok) {
                        playerActorState.fishSeat = fishRoomPlayerReconnectAnswer.seat
                        playerActorState.fishEscrowBullets = fishRoomPlayerReconnectAnswer.seatBullets
                        true
                    } else {
                        false
                    }
                }
                GameType.GameMoba -> {
                    val mobaRoomPlayerReconnectAnswer = Cluster.callMobaRoom(roomNodeId) { stub ->
                        stub.playerReconnect(
                            MobaRoomPlayerReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(playerActorState.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    mobaRoomPlayerReconnectAnswer != null && mobaRoomPlayerReconnectAnswer.ok
                }
                GameType.GameBall -> {
                    val ballRoomReconnectAnswer = Cluster.callBallRoom(roomNodeId) { stub ->
                        stub.playerReconnect(
                            BallRoomReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(playerActorState.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    ballRoomReconnectAnswer != null && ballRoomReconnectAnswer.ok
                }
                else -> {
                    val gomokuRoomPlayerReconnectAnswer = Cluster.callGomokuRoom(roomNodeId) { stub ->
                        stub.playerReconnect(
                            GomokuRoomPlayerReconnectAsk.newBuilder()
                                .setRoomId(roomId)
                                .setPlayerId(playerActorState.dbPlayer._id)
                                .setNewGameNodeId(selfGameId)
                                .setLatestBrief(brief)
                                .build(),
                        )
                    }
                    gomokuRoomPlayerReconnectAnswer != null && gomokuRoomPlayerReconnectAnswer.ok
                }
            }
            if (!reconnectOk) {
                playerActorState.roomId = null
                playerActorState.roomNodeId = null
                playerActorState.activeGameType = GameType.GameUnknown
            }
        }
        logger.info { "PlayerActor 登录完成: playerId=${playerActorState.dbPlayer._id}, inRoom=$inRoom, gameType=$activeGameType, roomId=$roomId" }
    }

    /*
     功能：通知相关节点玩家离线，处理退队退款并强制保存最终主档。
     */
    suspend fun handleLogout(playerActor: PlayerActor) {
        // 1. 校验 Actor 状态并通知 Center 标记玩家下线
        if (!playerActor.hasState()) {
            playerActor.close()
            return
        }
        val playerActorState = playerActor.state
        val playerId = playerActorState.dbPlayer._id
        val selfGameId = NodeContext.selfNodeIdValue

        //通知中心服，玩家下线了
        val centerPlayerOfflineAnswer = Cluster.callCenter { stub ->
            stub.playerOffline(
                CenterPlayerOfflineAsk.newBuilder()
                    .setPlayerId(playerId)
                    .setGameNodeId(selfGameId)
                    .build(),
            )
        }

        // 2. 处理退队退款（五子棋/MOBA/球球匹配预扣豆与增益道具返还）并重置排队态
        // 如果之前正在五子棋匹配，退还五子棋预扣的 50 豆（斗地主与麻将匹配不预扣豆）
        if (centerPlayerOfflineAnswer != null && centerPlayerOfflineAnswer.removedFromGomokuMatch) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + GomokuConfigModule.matchEntryFee)
            rankService.syncPlayerRank(playerActorState.dbPlayer)
            logger.info { "玩家下线时自动退出五子棋匹配队列并退还 ${GomokuConfigModule.matchEntryFee} 豆: playerId=$playerId" }
        }
        if (centerPlayerOfflineAnswer != null && centerPlayerOfflineAnswer.removedFromMobaMatch && centerPlayerOfflineAnswer.mobaMatchRefundBeans > 0L) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + centerPlayerOfflineAnswer.mobaMatchRefundBeans)
            rankService.syncPlayerRank(playerActorState.dbPlayer)
            logger.info { "玩家下线时自动退出英雄峡谷 5v5 匹配并退还 ${centerPlayerOfflineAnswer.mobaMatchRefundBeans} 豆: playerId=$playerId" }
        }
        if (centerPlayerOfflineAnswer != null && centerPlayerOfflineAnswer.removedFromBallMatch) {
            if (centerPlayerOfflineAnswer.ballMatchRefundBeans > 0L) {
                playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + centerPlayerOfflineAnswer.ballMatchRefundBeans)
                rankService.syncPlayerRank(playerActorState.dbPlayer)
            }
            if (centerPlayerOfflineAnswer.ballMatchRefundBoost > 0) {
                itemService.restorePendingBallBoost(playerActorState, centerPlayerOfflineAnswer.ballMatchRefundBoost)
            }
            logger.info {
                "玩家下线时自动退出球球大作战匹配并退还 ${centerPlayerOfflineAnswer.ballMatchRefundBeans} 豆 / boost=${centerPlayerOfflineAnswer.ballMatchRefundBoost}: playerId=$playerId"
            }
        }
        playerActorState.matchingGameType = GameType.GameUnknown
        playerActorState.matchingTierId = 0

        // 3. 若仍在对局房间中，按玩法通知对应房间节点切换为离线/托管状态
        // 如果之前在房间中，按玩法通知对应房间服务标记离线
        val activeRoomId = playerActorState.roomId
        val activeRoomNode = playerActorState.roomNodeId
        if (activeRoomId != null && activeRoomNode != null) {
            when (playerActorState.activeGameType) {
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
        slgService.onPlayerLogout(playerActorState)

        //db落库
        val saved = playerSaveManager.saveProfileOnLogout(playerActorState)

        //在线状态移除
        playerOnlineService.removePlayerOnline(playerId)

        //玩家actor移除
        playerActor.close()

        if (saved) {
            logger.info { "PlayerActor 下线保存完成: playerId=$playerId" }
        } else {
            logger.error { "PlayerActor 下线保存失败，已释放玩家状态: playerId=$playerId" }
        }
    }

}
