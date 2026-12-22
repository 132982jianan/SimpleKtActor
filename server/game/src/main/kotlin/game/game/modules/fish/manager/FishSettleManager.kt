package game.game.modules.fish.manager

import game.common.actor.Actor
import game.common.db.DbPlayer
import game.common.db.model.FishPlayerStats
import game.common.modules.event.EventService
import game.common.mongo.Db
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.event.model.PlayerFishCaughtEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.actor.PlayerActor
import game.game.modules.rank.RankService
import game.game.modules.task.TaskService
import game.proto.FishSeatChangeReason
import game.proto.FishSessionSummaryPush
import game.proto.GameType
import game.rpc.proto.CenterUpdateBriefAsk
import game.rpc.proto.FishRoomSessionStats
import game.rpc.proto.GameFishRewardBatchAnswer
import game.rpc.proto.GameFishRewardBatchAsk
import game.rpc.proto.GameFishSeatLeaveSettleAnswer
import game.rpc.proto.GameFishSeatLeaveSettleAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：捕鱼收益批量入账与离座/退房/断线超时托管子弹结清管理器（支持在线 PlayerActor 与离线 MongoDB 原子写入）。
 */
object FishSettleManager : IService {
    private val logger = KotlinLogging.logger {}

    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val taskService: TaskService
        get() = SingletonFactory.getInst(TaskService::class.java)

    /*
     功能：在在线玩家 PlayerActor 邮箱内串行入账 Room 周期回写的捕获豆子与战绩，刷新豆子榜并派发捕鱼任务事件。
     */
    suspend fun applyOnlineRewardBatch(
        actor: PlayerActor,
        ask: GameFishRewardBatchAsk,
    ): GameFishRewardBatchAnswer {
        // 1. 校验玩家 Actor 在线态并将批量捕鱼收益与统计合并到玩家档案
        if (!actor.hasState()) {
            return GameFishRewardBatchAnswer.newBuilder().setOk(false).build()
        }
        val state = actor.state.player
        state.dbPlayer = applyRewardStatsToProfile(
            profile = state.dbPlayer,
            returnedBullets = 0L,
            beansEarned = ask.beansEarned,
            caughtCount = ask.caughtCount,
            bossCaughtCount = ask.bossCaughtCount,
            bulletsFired = ask.bulletsFired,
            maxSingleReward = ask.maxSingleReward,
        )

        // 2. 有捕获记录时派发捕鱼任务进度事件
        if (ask.caughtCount > 0 || ask.bossCaughtCount > 0) {
            eventService.sendEventData(
                PlayerFishCaughtEventData(
                    player = state,
                    caughtCount = ask.caughtCount,
                    bossCaughtCount = ask.bossCaughtCount,
                    earnedBeans = ask.beansEarned,
                    happenedAtMillis = if (ask.happenedAtMillis > 0L) ask.happenedAtMillis else GameClock.nowMillis(),
                ),
            )
        }

        // 3. 同步排行榜、Center 玩家摘要及客户端资产并返回最新豆子余额
        val latestPlayer = state.dbPlayer
        rankService.syncPlayerRank(latestPlayer)
        playerService.postCenterUpdatePlayerBrief(latestPlayer, online = true)
        playerService.postPlayerInfoSync(state)

        return GameFishRewardBatchAnswer.newBuilder()
            .setOk(true)
            .setNewBeans(latestPlayer.beans)
            .build()
    }

    /*
     功能：当捕鱼分红或批量收益回写时玩家已离线，安全落库至 MongoDB 并刷新豆子榜与离线捕鱼任务。
     */
    suspend fun applyOfflineRewardBatch(ask: GameFishRewardBatchAsk): GameFishRewardBatchAnswer {
        // 1. 从 MongoDB 加载离线玩家档案
        val storedPlayer = Db.dbPlayer.findOne(ask.playerId)
        if (storedPlayer == null) {
            logger.warn { "离线捕鱼收益入账找不到玩家文档: playerId=${ask.playerId}" }
            return GameFishRewardBatchAnswer.newBuilder().setOk(false).build()
        }
        // 2. 合并捕鱼收益、累计离线任务进度并写回数据库
        val baseUpdated = applyRewardStatsToProfile(
            profile = storedPlayer,
            returnedBullets = 0L,
            beansEarned = ask.beansEarned,
            caughtCount = ask.caughtCount,
            bossCaughtCount = ask.bossCaughtCount,
            bulletsFired = ask.bulletsFired,
            maxSingleReward = ask.maxSingleReward,
        )
        val settledPlayer = taskService.recordOfflineFishCaught(
            profile = baseUpdated,
            caughtCount = ask.caughtCount,
            bossCaughtCount = ask.bossCaughtCount,
            earnedBeans = ask.beansEarned,
            happenedAtMillis = ask.happenedAtMillis,
        )
        Db.dbPlayer.replace(settledPlayer)
        // 3. 刷新排行榜与 Center 离线玩家摘要后返回最新豆子余额
        rankService.syncPlayerRank(settledPlayer)
        Cluster.postCenter { stub ->
            stub.updatePlayerBrief(
                CenterUpdateBriefAsk.newBuilder()
                    .setBrief(settledPlayer.toBrief(online = false))
                    .build(),
            )
        }
        return GameFishRewardBatchAnswer.newBuilder()
            .setOk(true)
            .setNewBeans(settledPlayer.beans)
            .build()
    }

    /*
     功能：在在线玩家 PlayerActor 邮箱内处理挂机起立、断线超时或停服离座通知，归还托管剩余子弹与未结清收益并推送战报。
     */
    suspend fun applyOnlineSeatLeaveSettle(
        actor: PlayerActor,
        ask: GameFishSeatLeaveSettleAsk,
    ): GameFishSeatLeaveSettleAnswer {
        // 1. 校验玩家 Actor 在线态，清理座位托管并在退房时解除房间绑定
        if (!actor.hasState()) {
            return GameFishSeatLeaveSettleAnswer.newBuilder().setOk(false).build()
        }
        val state = actor.state.player
        if (state.activeGameType == GameType.GameFishing && state.roomId == ask.roomId) {
            state.fishSeat = -1
            state.fishEscrowBullets = 0L
            if (ask.leftRoom) {
                state.roomId = null
                state.roomNodeId = null
                state.activeGameType = GameType.GameUnknown
            }
        }

        // 2. 组装本场战报统计并调用共用结清逻辑归还余弹与收益
        val sessionStats = FishRoomSessionStats.newBuilder()
            .setTierId(ask.tierId)
            .setTierName(ask.tierName)
            .setBulletsFired(ask.sessionBulletsFired)
            .setFishCaught(ask.sessionFishCaught)
            .setBossCaught(ask.sessionBossCaught)
            .setBeansEarned(ask.sessionBeansEarned)
            .build()

        applySeatLeaveSettlement(
            player = state,
            roomId = ask.roomId,
            reason = ask.reason,
            returnedBullets = ask.returnedBullets,
            pendingBeans = ask.pendingBeans,
            pendingCaught = ask.pendingCaught,
            pendingBossCaught = ask.pendingBossCaught,
            pendingBulletsFired = ask.pendingBulletsFired,
            pendingMaxSingleReward = ask.pendingMaxSingleReward,
            sessionStats = sessionStats,
            happenedAtMillis = ask.happenedAtMillis,
        )

        // 3. 返回结算后的最新子弹与豆子余额
        return GameFishSeatLeaveSettleAnswer.newBuilder()
            .setOk(true)
            .setCurrentBullets(state.dbPlayer.fishBullets)
            .setCurrentBeans(state.dbPlayer.beans)
            .build()
    }

    /*
     功能：玩家已离线（如 30 秒断线超时或停服）时将剩余托管子弹与未入账收益安全写回 MongoDB 并刷新豆子榜与任务。
     */
    suspend fun applyOfflineSeatLeaveSettle(ask: GameFishSeatLeaveSettleAsk): GameFishSeatLeaveSettleAnswer {
        // 1. 从 MongoDB 加载离线玩家档案
        val storedPlayer = Db.dbPlayer.findOne(ask.playerId)
        if (storedPlayer == null) {
            logger.warn { "离线捕鱼离座结清找不到玩家文档: playerId=${ask.playerId}" }
            return GameFishSeatLeaveSettleAnswer.newBuilder().setOk(false).build()
        }
        // 2. 退还托管余弹、合并未结清捕鱼收益与离线任务进度并持久化
        val baseUpdated = applyRewardStatsToProfile(
            profile = storedPlayer,
            returnedBullets = ask.returnedBullets,
            beansEarned = ask.pendingBeans,
            caughtCount = ask.pendingCaught,
            bossCaughtCount = ask.pendingBossCaught,
            bulletsFired = ask.pendingBulletsFired,
            maxSingleReward = ask.pendingMaxSingleReward,
        )
        val settledPlayer = taskService.recordOfflineFishCaught(
            profile = baseUpdated,
            caughtCount = ask.pendingCaught,
            bossCaughtCount = ask.pendingBossCaught,
            earnedBeans = ask.pendingBeans,
            happenedAtMillis = ask.happenedAtMillis,
        )
        Db.dbPlayer.replace(settledPlayer)
        // 3. 刷新排行榜与 Center 离线玩家摘要并返回最新余额
        rankService.syncPlayerRank(settledPlayer)
        Cluster.postCenter { stub ->
            stub.updatePlayerBrief(
                CenterUpdateBriefAsk.newBuilder()
                    .setBrief(settledPlayer.toBrief(online = false))
                    .build(),
            )
        }
        logger.info {
            "离线捕鱼离座退弹结清完成: playerId=${ask.playerId}, returnedBullets=${ask.returnedBullets}, pendingBeans=${ask.pendingBeans}, reason=${ask.reason}"
        }
        return GameFishSeatLeaveSettleAnswer.newBuilder()
            .setOk(true)
            .setCurrentBullets(settledPlayer.fishBullets)
            .setCurrentBeans(settledPlayer.beans)
            .build()
    }

    /*
     功能：在线玩家主动起立、主动退房、挂机踢座共用结清入口：归还托管子弹与未结清收益、立存主档并下发本场战报。
     */
    suspend fun applySeatLeaveSettlement(
        player: Player,
        roomId: Long,
        reason: FishSeatChangeReason,
        returnedBullets: Long,
        pendingBeans: Long,
        pendingCaught: Int,
        pendingBossCaught: Int,
        pendingBulletsFired: Long,
        pendingMaxSingleReward: Long,
        sessionStats: FishRoomSessionStats,
        happenedAtMillis: Long = GameClock.nowMillis(),
    ) {
        // 1. 将归还子弹与未结清收益合入玩家主档并派发捕鱼任务事件
        player.dbPlayer = applyRewardStatsToProfile(
            profile = player.dbPlayer,
            returnedBullets = returnedBullets,
            beansEarned = pendingBeans,
            caughtCount = pendingCaught,
            bossCaughtCount = pendingBossCaught,
            bulletsFired = pendingBulletsFired,
            maxSingleReward = pendingMaxSingleReward,
        )

        if (pendingCaught > 0 || pendingBossCaught > 0) {
            eventService.sendEventData(
                PlayerFishCaughtEventData(
                    player = player,
                    caughtCount = pendingCaught,
                    bossCaughtCount = pendingBossCaught,
                    earnedBeans = pendingBeans,
                    happenedAtMillis = if (happenedAtMillis > 0L) happenedAtMillis else GameClock.nowMillis(),
                ),
            )
        }

        // 2. 立即存盘并同步排行榜、Center 玩家摘要及客户端资产
        playerService.saveChangedProfile(player)
        rankService.syncPlayerRank(player.dbPlayer)
        playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
        playerService.postPlayerInfoSync(player)

        // 3. 向客户端推送本场捕鱼结算战报
        playerService.postToClient(
            player,
            FishSessionSummaryPush.newBuilder()
                .setRoomId(roomId)
                .setTierId(sessionStats.tierId)
                .setTierName(sessionStats.tierName)
                .setReason(reason)
                .setBulletsFired(sessionStats.bulletsFired)
                .setFishCaught(sessionStats.fishCaught)
                .setBossCaught(sessionStats.bossCaught)
                .setBeansEarned(sessionStats.beansEarned)
                .setReturnedBullets(returnedBullets.coerceAtLeast(0L))
                .setCurrentBullets(player.dbPlayer.fishBullets)
                .setCurrentBeans(player.dbPlayer.beans)
                .build(),
        )
    }

    private fun applyRewardStatsToProfile(
        profile: DbPlayer,
        returnedBullets: Long,
        beansEarned: Long,
        caughtCount: Int,
        bossCaughtCount: Int,
        bulletsFired: Long,
        maxSingleReward: Long,
    ): DbPlayer {
        // 1. 钳制非负增量并累计捕鱼战绩统计字段
        val safeReturned = returnedBullets.coerceAtLeast(0L)
        val safeBeans = beansEarned.coerceAtLeast(0L)
        val oldStats: FishPlayerStats = profile.fishStats
        val updatedStats = oldStats.copy(
            totalCaught = oldStats.totalCaught + caughtCount.coerceAtLeast(0).toLong(),
            bossCaught = oldStats.bossCaught + bossCaughtCount.coerceAtLeast(0),
            totalBulletsFired = oldStats.totalBulletsFired + bulletsFired.coerceAtLeast(0L),
            totalBeansEarned = oldStats.totalBeansEarned + safeBeans,
            maxSingleReward = maxOf(oldStats.maxSingleReward, maxSingleReward.coerceAtLeast(0L)),
        )
        // 2. 更新豆子、子弹库存与战绩统计后返回新玩家档案
        return profile
            .withBeans((profile.beans + safeBeans).coerceAtLeast(0L))
            .withFishBullets((profile.fishBullets + safeReturned).coerceAtLeast(0L))
            .copy(
                fishStats = updatedStats,
            )
    }
}
