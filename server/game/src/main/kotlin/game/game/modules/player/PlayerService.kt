package game.game.modules.player

import com.google.protobuf.ByteString
import com.google.protobuf.Message
import game.common.actor.Actor
import game.common.db.DbPlayer
import game.common.modules.event.EventService
import game.common.proto.ClientMsgProtocol
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.clientMessage.registry.PlayerRequestRegistry
import game.game.modules.event.model.PlayerMinuteHeartbeatEventData
import game.game.modules.ddz.DdzService
import game.game.modules.fish.FishService
import game.game.modules.gomoku.GomokuService
import game.game.modules.mj.MjService
import game.game.modules.moba.MobaService
import game.game.modules.slg.SlgService
import game.game.modules.player.manager.PlayerActorManager
import game.game.modules.player.manager.PlayerDailyResetManager
import game.game.modules.player.manager.PlayerOfflineManager
import game.game.modules.player.manager.PlayerSaveManager
import game.game.modules.player.manager.PlayerSyncManager
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
import game.proto.MsgId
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
import game.rpc.proto.GameGuildChangedAnswer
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
import game.rpc.proto.PlayerClientMsgAsk
import game.rpc.proto.PlayerLoginAnswer
import game.rpc.proto.PlayerLoginAsk
import game.rpc.proto.PlayerLogoutAnswer
import game.rpc.proto.PlayerLogoutAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：Game 玩家领域的唯一对外服务入口，全部跨模块调用使用 Protobuf 消息通信。
 */
object PlayerService : IService {
    private const val MINUTE_HEARTBEAT_INTERVAL_MILLIS = 60_000L

    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    private val playerDailyResetManager: PlayerDailyResetManager
        get() = SingletonFactory.getInst(PlayerDailyResetManager::class.java)

    private val playerSaveManager: PlayerSaveManager
        get() = SingletonFactory.getInst(PlayerSaveManager::class.java)

    private val logger = KotlinLogging.logger {}

    private val playerRequestRegistry: PlayerRequestRegistry
        get() = SingletonFactory.getInst(PlayerRequestRegistry::class.java)

    private val playerSyncManager: PlayerSyncManager
        get() = SingletonFactory.getInst(PlayerSyncManager::class.java)

    // 玩家在线 Actor 管理器
    private val playerActorManager: PlayerActorManager
        get() = SingletonFactory.getInst(PlayerActorManager::class.java)

    // 离线玩家对局结算与公会同步兜底管理器
    private val playerOfflineManager: PlayerOfflineManager
        get() = SingletonFactory.getInst(PlayerOfflineManager::class.java)

    private val gomokuService: GomokuService
        get() = SingletonFactory.getInst(GomokuService::class.java)

    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    /*
     功能：受理玩家上线登录请求。
     */
    suspend fun callPlayerActorLogin(playerId: Long, playerLoginAsk: PlayerLoginAsk): PlayerLoginAnswer {
        return playerActorManager.callPlayerActorLogin(playerId, playerLoginAsk)
    }

    /*
     功能：受理玩家登出下线请求。
     */
    suspend fun callPlayerActorLogout(playerId: Long, playerLogoutAsk: PlayerLogoutAsk): PlayerLogoutAnswer {
        return playerActorManager.callPlayerActorLogout(playerId, playerLogoutAsk)
    }

    /*
     功能：受理玩家客户端上行业务消息。
     */
    fun postPlayerActorClientMsg(playerId: Long, playerClientMsgAsk: PlayerClientMsgAsk): Boolean {
        return playerActorManager.postPlayerActorClientMsg(playerId, playerClientMsgAsk)
    }

    /*
     功能：异步投递玩家心跳至 PlayerActor。
     */
    fun postPlayerActorHeartbeat(playerId: Long): Boolean {
        return playerActorManager.postPlayerActorHeartbeat(playerId)
    }

    /*
     功能：向指定在线玩家推送下行消息。
     */
    fun postPlayerActorPush(gamePushPlayerAsk: GamePushPlayerAsk): GamePushPlayerAnswer {
        return playerActorManager.postPlayerActorPush(gamePushPlayerAsk)
    }

    /*
     功能：向本 Game 全部在线玩家广播消息。
     */
    fun postAllPlayerActorBroadcast(gameBroadcastAsk: GameBroadcastAsk): GameBroadcastAnswer {
        return playerActorManager.postAllPlayerActorBroadcast(gameBroadcastAsk)
    }

    /*
     功能：向本 Game 多名指定在线玩家批量推送同一客户端下行消息（捕鱼 20Hz 场景广播）。
     */
    fun postPlayerActorBatchPush(gameBatchPushAsk: GameBatchPushAsk): GameBatchPushAnswer {
        return playerActorManager.postPlayerActorBatchPush(gameBatchPushAsk)
    }

    /*
     功能：通知玩家五子棋匹配成功并绑定五子棋房间。
     */
    suspend fun callPlayerActorGomokuMatchSuccess(gameGomokuMatchSuccessAsk: GameGomokuMatchSuccessAsk): GameGomokuMatchSuccessAnswer {
        return playerActorManager.callPlayerActorGomokuMatchSuccess(gameGomokuMatchSuccessAsk)
    }

    /*
     功能：处理玩家五子棋对局结算（在线走 PlayerActor 串行处理，离线走 GomokuService 兜底落库）。
     */
    suspend fun callPlayerActorOrOfflineGomokuGameSettle(gameGomokuSettleAsk: GameGomokuSettleAsk): GameGomokuSettleAnswer {
        val onlineAnswer = playerActorManager.callPlayerActorGomokuGameSettle(gameGomokuSettleAsk)
        if (onlineAnswer != null) {
            return onlineAnswer
        }
        return gomokuService.applyOfflineGomokuSettlement(gameGomokuSettleAsk)
    }

    /*
     功能：通知玩家公会归属变更（不在线时同步更新持久化文档）。
     */
    suspend fun postPlayerActorOrOfflineGuildChanged(gameGuildChangedAsk: GameGuildChangedAsk): GameGuildChangedAnswer {
        val delivered = playerActorManager.postPlayerActorGuildChanged(gameGuildChangedAsk)
        if (!delivered) {
            playerOfflineManager.updateOfflineGuild(gameGuildChangedAsk)
        }
        return GameGuildChangedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：通知在线卖家拍卖成交并自动发放豆子收益（不在线时返回 ok=false，由 Center 保留待下次登录自动补偿）。
     */
    suspend fun callPlayerActorAuctionSellerPayout(gameAuctionSellerPayoutAsk: GameAuctionSellerPayoutAsk): GameAuctionSellerPayoutAnswer {
        return playerActorManager.callPlayerActorAuctionSellerPayout(gameAuctionSellerPayoutAsk)
    }

    /*
     功能：通知玩家斗地主匹配成功并绑定斗地主房间。
     */
    suspend fun callPlayerActorDdzMatchSuccess(gameDdzMatchSuccessAsk: GameDdzMatchSuccessAsk): GameDdzMatchSuccessAnswer {
        return playerActorManager.callPlayerActorDdzMatchSuccess(gameDdzMatchSuccessAsk)
    }

    /*
     功能：处理玩家斗地主终局两阶段结算（在线走 PlayerActor 串行处理，离线走 DdzService 兜底落库）。
     */
    suspend fun callPlayerActorOrOfflineDdzGameSettle(gameDdzSettleAsk: GameDdzSettleAsk): GameDdzSettleAnswer {
        val onlineAnswer = playerActorManager.callPlayerActorDdzGameSettle(gameDdzSettleAsk)
        if (onlineAnswer != null) {
            return onlineAnswer
        }
        return ddzService.applyOfflineDdzSettlement(gameDdzSettleAsk)
    }

    /*
     功能：通知玩家麻将匹配成功并绑定麻将房间。
     */
    suspend fun callPlayerActorMjMatchSuccess(gameMjMatchSuccessAsk: GameMjMatchSuccessAsk): GameMjMatchSuccessAnswer {
        return playerActorManager.callPlayerActorMjMatchSuccess(gameMjMatchSuccessAsk)
    }

    /*
     功能：处理玩家麻将终局两阶段结算（在线走 PlayerActor 串行处理，离线走 MjService 兜底落库）。
     */
    suspend fun callPlayerActorOrOfflineMjGameSettle(gameMjSettleAsk: GameMjSettleAsk): GameMjSettleAnswer {
        val onlineAnswer = playerActorManager.callPlayerActorMjGameSettle(gameMjSettleAsk)
        if (onlineAnswer != null) {
            return onlineAnswer
        }
        return mjService.applyOfflineMjSettlement(gameMjSettleAsk)
    }

    /*
     功能：处理捕鱼周期批量捕获收益入账（在线走 PlayerActor 串行处理，离线走 FishService 兜底落库）。
     */
    suspend fun callPlayerActorOrOfflineFishRewardBatch(gameFishRewardBatchAsk: GameFishRewardBatchAsk): GameFishRewardBatchAnswer {
        val onlineAnswer = playerActorManager.callPlayerActorFishRewardBatch(gameFishRewardBatchAsk)
        if (onlineAnswer != null) {
            return onlineAnswer
        }
        return fishService.applyOfflineFishRewardBatch(gameFishRewardBatchAsk)
    }

    /*
     功能：处理捕鱼挂机、断线超时或停服离座退弹与收益结清（在线走 PlayerActor，离线走 FishService 兜底落库）。
     */
    suspend fun callPlayerActorOrOfflineFishSeatLeaveSettle(
        gameFishSeatLeaveSettleAsk: GameFishSeatLeaveSettleAsk,
    ): GameFishSeatLeaveSettleAnswer {
        val onlineAnswer = playerActorManager.callPlayerActorFishSeatLeaveSettle(gameFishSeatLeaveSettleAsk)
        if (onlineAnswer != null) {
            return onlineAnswer
        }
        return fishService.applyOfflineFishSeatLeaveSettle(gameFishSeatLeaveSettleAsk)
    }

    /*
     功能：通知玩家英雄峡谷匹配/人机/约战开局成功并绑定房间。
     */
    suspend fun callPlayerActorMobaMatchSuccess(gameMobaMatchSuccessAsk: GameMobaMatchSuccessAsk): GameMobaMatchSuccessAnswer {
        return playerActorManager.callPlayerActorMobaMatchSuccess(gameMobaMatchSuccessAsk)
    }

    /*
     功能：处理英雄峡谷终局结算（在线走 PlayerActor 串行处理，离线走 MobaService 兜底落库）。
     */
    suspend fun callPlayerActorOrOfflineMobaGameSettle(gameMobaSettleAsk: GameMobaSettleAsk): GameMobaSettleAnswer {
        val onlineAnswer = playerActorManager.callPlayerActorMobaGameSettle(gameMobaSettleAsk)
        if (onlineAnswer != null) {
            return onlineAnswer
        }
        return mobaService.applyOfflineMobaSettlement(gameMobaSettleAsk)
    }

    /*
     功能：向在线好友投递 5v5 约战邀请弹窗推送。
     */
    fun postPlayerActorMobaCustomInvite(gameMobaInvitePushAsk: GameMobaInvitePushAsk): GameMobaInvitePushAnswer {
        return playerActorManager.postPlayerActorMobaCustomInvite(gameMobaInvitePushAsk)
    }

    /*
     功能：通知在线玩家已离开或被请出好友约战备战厅。
     */
    fun postPlayerActorMobaCustomLobbyLeft(gameMobaCustomLobbyLeftAsk: GameMobaCustomLobbyLeftAsk): GameMobaCustomLobbyLeftAnswer {
        return playerActorManager.postPlayerActorMobaCustomLobbyLeft(gameMobaCustomLobbyLeftAsk)
    }

    /*
     功能：通知玩家球球大作战匹配成功并绑定房间。
     */
    suspend fun callPlayerActorBallMatchSuccess(gameBallMatchSuccessAsk: GameBallMatchSuccessAsk): GameBallMatchSuccessAnswer {
        return playerActorManager.callPlayerActorBallMatchSuccess(gameBallMatchSuccessAsk)
    }

    /*
     功能：尝试在在线 PlayerActor 中执行球球终局结算；若玩家已不在线返回 online=false 由 Room 走邮件补发。
     */
    suspend fun callPlayerActorBallGameSettle(gameBallSettleAsk: GameBallSettleAsk): GameBallSettleAnswer {
        return playerActorManager.callPlayerActorBallGameSettle(gameBallSettleAsk)
            ?: GameBallSettleAnswer.newBuilder().setOnline(false).setOk(false).build()
    }

    /*
     功能：将玩家简要资料和在线状态同步给 Center。
     */
    fun postCenterUpdatePlayerBrief(dbPlayer: DbPlayer, online: Boolean) {
        playerSyncManager.postCenterUpdatePlayerBrief(dbPlayer, online)
    }

    /*
     功能：向当前客户端推送最新的玩家资料与资产。
     */
    fun postPlayerInfoSync(playerActorState: PlayerActorState) {
        playerSyncManager.postPlayerInfoSync(playerActorState)
    }

    /*
     功能：将业务响应或推送发送给玩家当前绑定的客户端连接。
     */
    fun postToClient(playerActorState: PlayerActorState, message: Message) {
        playerSyncManager.postToClient(playerActorState, message)
    }

    /*
     功能：将已编码的跨节点消息按原协议号转发给客户端。
     */
    fun postBytesToClient(playerActorState: PlayerActorState, msgId: MsgId, body: ByteString) {
        playerSyncManager.postBytesToClient(playerActorState, msgId, body)
    }

    /*
     功能：在 PlayerActor 邮箱内将跨节点推送消息转发至当前绑定的客户端连接。
     */
    fun handleForwardPush(playerActor: PlayerActor, gamePushPlayerAsk: GamePushPlayerAsk) {
        if (!playerActor.hasState()) {
            return
        }
        postBytesToClient(playerActor.state, gamePushPlayerAsk.msgId, gamePushPlayerAsk.body)
    }

    /*
     功能：加载或创建角色，绑定会话并检查是否需要恢复未结束的对局。
     */
    suspend fun handlePlayerLogin(
        playerActor: PlayerActor,
        playerLoginAsk: PlayerLoginAsk,
        spawning: Boolean,
    ) {
        playerActorManager.handleLogin(playerActor, playerLoginAsk, spawning)
    }

    /*
     功能：处理玩家下线，等待最终主档写入后关闭玩家 Actor。
     */
    suspend fun saveAndLogoutPlayer(playerActor: PlayerActor) {
        playerActorManager.handleLogout(playerActor)
    }

    /*
     功能：检查在线玩家业务日期是否跨天并触发跨日模块数据同步。
     */
    suspend fun checkPlayerDay(playerActor: PlayerActor) {
        if (!playerActor.hasState()) {
            return
        }
        playerDailyResetManager.synchronize(playerActor.state, login = false)
    }

    /*
     功能：在玩家邮箱内执行心跳检测，按分钟节流发布 PlayerMinuteHeartbeatEventData（参考 SLM heartbeatMinute）。
     */
    suspend fun handlePlayerHeartbeat(playerActor: PlayerActor) {
        if (!playerActor.hasState()) {
            return
        }
        val playerActorState = playerActor.state
        val nowMillis = GameClock.nowMillis()
        val nextBeat = playerActorState.nextMinuteHeartbeatMillis
        val due = nextBeat <= nowMillis || nextBeat - nowMillis > MINUTE_HEARTBEAT_INTERVAL_MILLIS
        if (!due) {
            return
        }
        playerActorState.nextMinuteHeartbeatMillis = nowMillis + MINUTE_HEARTBEAT_INTERVAL_MILLIS
        eventService.sendEventData(PlayerMinuteHeartbeatEventData(playerActorState, nowMillis)) { listenerClass, exception ->
            logger.error(exception) { "玩家分钟级心跳监听异常: playerId=${playerActorState.playerId}, listener=${listenerClass.name}" }
        }
    }

    /*
     功能：按协议找到 Game 领域 Handler，在当前玩家邮箱内执行。
     */
    suspend fun dispatchPlayerRequest(playerActor: PlayerActor, playerClientMsgAsk: PlayerClientMsgAsk) {
        // 1. 校验玩家 Actor 状态与当前绑定会话一致性，并按 msgId 查找业务处理器
        if (!playerActor.hasState()) {
            return
        }
        val playerActorState = playerActor.state
        if (playerActorState.sessionId != playerClientMsgAsk.sessionId) {
            return
        }
        val handler = playerRequestRegistry.find<PlayerActor>(playerClientMsgAsk.msgId)
        if (handler == null) {
            logger.warn { "未注册的玩家请求：playerId=${playerActorState.playerId}, msgId=${playerClientMsgAsk.msgIdValue}" }
            return
        }

        // 2. 分发执行请求，若反序列化失败则回发非法请求错误响应
        if (!handler.dispatchPlayerRequest(playerActor, playerClientMsgAsk.body, playerActorState.dbPlayer.accountId, playerActorState.playerId)) {
            val reply = ClientMsgProtocol.buildInvalidRequestReply(playerClientMsgAsk.msgId, remainBeans = playerActorState.dbPlayer.beans)
            postBytesToClient(playerActorState, reply.msgId, reply.body)
        }
    }

    /*
     功能：在玩家自己的邮箱内检查主档变更并执行定时存盘。
     */
    suspend fun saveChangedProfile(playerActor: PlayerActor) {
        if (!playerActor.hasState()) {
            return
        }
        playerSaveManager.saveChangedProfile(playerActor.state)
    }

    /*
     功能：检查并持久化已变更的玩家状态主档。
     */
    suspend fun saveChangedProfile(playerActorState: PlayerActorState) {
        playerSaveManager.saveChangedProfile(playerActorState)
    }

    /*
     功能：受理 SLG 部队归城回写（在线走 PlayerActor，离线直接安全落库兜底）。
     */
    suspend fun callPlayerActorOrOfflineSlgTroopReturn(gameSlgTroopReturnAsk: GameSlgTroopReturnAsk): GameSlgTroopReturnAnswer {
        return playerActorManager.callPlayerActorSlgTroopReturn(gameSlgTroopReturnAsk)
            ?: slgService.applyOfflineTroopReturn(gameSlgTroopReturnAsk)
    }

    /*
     功能：受理 SLG 实时战斗结算（在线走 PlayerActor，离线直接安全落库兜底）。
     */
    suspend fun callPlayerActorOrOfflineSlgBattleSettle(gameSlgBattleSettleAsk: GameSlgBattleSettleAsk): GameSlgBattleSettleAnswer {
        return playerActorManager.callPlayerActorSlgBattleSettle(gameSlgBattleSettleAsk)
            ?: slgService.applyOfflineBattleSettle(gameSlgBattleSettleAsk)
    }

    /*
     功能：受理 SLG 主城被攻破掠夺与城破飞城通知（在线走 PlayerActor，离线直接安全落库兜底）。
     */
    suspend fun callPlayerActorSlgCityPlundered(gameSlgCityPlunderedAsk: GameSlgCityPlunderedAsk): GameSlgCityPlunderedAnswer {
        return playerActorManager.callPlayerActorSlgCityPlundered(gameSlgCityPlunderedAsk)
            ?: slgService.applyOfflineCityPlundered(gameSlgCityPlunderedAsk)
    }

    /*
     功能：受理 SLG 盟友帮助减时通知。
     */
    suspend fun callPlayerActorSlgGuildHelpApplied(gameSlgGuildHelpAppliedAsk: GameSlgGuildHelpAppliedAsk): GameSlgGuildHelpAppliedAnswer {
        return playerActorManager.callPlayerActorSlgGuildHelpApplied(gameSlgGuildHelpAppliedAsk)
            ?: GameSlgGuildHelpAppliedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：受理 SLG 跨服 KvK 结算强制返乡通知。
     */
    suspend fun callPlayerActorSlgKvkForceReturn(gameSlgKvkForceReturnAsk: GameSlgKvkForceReturnAsk): GameSlgKvkForceReturnAnswer {
        return playerActorManager.callPlayerActorSlgKvkForceReturn(gameSlgKvkForceReturnAsk)
            ?: GameSlgKvkForceReturnAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：受理 Insight 运维发放 SLG 资源/道具请求。
     */
    suspend fun callPlayerActorAdminGrantSlgItems(gameAdminGrantSlgItemsAsk: GameAdminGrantSlgItemsAsk): GameAdminGrantSlgItemsAnswer {
        return playerActorManager.callPlayerActorAdminGrantSlgItems(gameAdminGrantSlgItemsAsk)
            ?: GameAdminGrantSlgItemsAnswer.newBuilder().setOk(false).setMessage("玩家当前未在本节点在线").build()
    }
}
