package game.game.modules.fish.manager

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
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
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
        playerActor: PlayerActor,
        gameFishRewardBatchAsk: GameFishRewardBatchAsk,
    ): GameFishRewardBatchAnswer {
        // 1. 校验玩家 Actor 在线态并将批量捕鱼收益与统计合并到玩家档案
        if (!playerActor.hasState()) {
            return GameFishRewardBatchAnswer.newBuilder().setOk(false).build()
        }
        val playerActorState = playerActor.state
        playerActorState.dbPlayer = applyRewardStatsToProfile(
            profile = playerActorState.dbPlayer,
            returnedBullets = 0L,
            beansEarned = gameFishRewardBatchAsk.beansEarned,
            caughtCount = gameFishRewardBatchAsk.caughtCount,
            bossCaughtCount = gameFishRewardBatchAsk.bossCaughtCount,
            bulletsFired = gameFishRewardBatchAsk.bulletsFired,
            maxSingleReward = gameFishRewardBatchAsk.maxSingleReward,
        )

        // 2. 有捕获记录时派发捕鱼任务进度事件
        if (gameFishRewardBatchAsk.caughtCount > 0 || gameFishRewardBatchAsk.bossCaughtCount > 0) {
            eventService.sendEventData(
                PlayerFishCaughtEventData(
                    playerActorState = playerActorState,
                    caughtCount = gameFishRewardBatchAsk.caughtCount,
                    bossCaughtCount = gameFishRewardBatchAsk.bossCaughtCount,
                    earnedBeans = gameFishRewardBatchAsk.beansEarned,
                    happenedAtMillis = if (gameFishRewardBatchAsk.happenedAtMillis > 0L) gameFishRewardBatchAsk.happenedAtMillis else GameClock.nowMillis(),
                ),
            )
        }

        // 3. 同步排行榜、Center 玩家摘要及客户端资产并返回最新豆子余额
        val latestPlayer = playerActorState.dbPlayer
        rankService.syncPlayerRank(latestPlayer)
        playerService.postCenterUpdatePlayerBrief(latestPlayer, online = true)
        playerService.postPlayerInfoSync(playerActorState)

        return GameFishRewardBatchAnswer.newBuilder()
            .setOk(true)
            .setNewBeans(latestPlayer.beans)
            .build()
    }

    /*
     功能：当捕鱼分红或批量收益回写时玩家已离线，安全落库至 MongoDB 并刷新豆子榜与离线捕鱼任务。
     */
    suspend fun applyOfflineRewardBatch(gameFishRewardBatchAsk: GameFishRewardBatchAsk): GameFishRewardBatchAnswer {
        // 1. 从 MongoDB 加载离线玩家档案
        val storedPlayer = Db.dbPlayer.findOne(gameFishRewardBatchAsk.playerId)
        if (storedPlayer == null) {
            logger.warn { "离线捕鱼收益入账找不到玩家文档: playerId=${gameFishRewardBatchAsk.playerId}" }
            return GameFishRewardBatchAnswer.newBuilder().setOk(false).build()
        }
        // 2. 合并捕鱼收益、累计离线任务进度并写回数据库
        val baseUpdated = applyRewardStatsToProfile(
            profile = storedPlayer,
            returnedBullets = 0L,
            beansEarned = gameFishRewardBatchAsk.beansEarned,
            caughtCount = gameFishRewardBatchAsk.caughtCount,
            bossCaughtCount = gameFishRewardBatchAsk.bossCaughtCount,
            bulletsFired = gameFishRewardBatchAsk.bulletsFired,
            maxSingleReward = gameFishRewardBatchAsk.maxSingleReward,
        )
        val settledPlayer = taskService.recordOfflineFishCaught(
            profile = baseUpdated,
            caughtCount = gameFishRewardBatchAsk.caughtCount,
            bossCaughtCount = gameFishRewardBatchAsk.bossCaughtCount,
            earnedBeans = gameFishRewardBatchAsk.beansEarned,
            happenedAtMillis = gameFishRewardBatchAsk.happenedAtMillis,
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
        playerActor: PlayerActor,
        gameFishSeatLeaveSettleAsk: GameFishSeatLeaveSettleAsk,
    ): GameFishSeatLeaveSettleAnswer {
        // 1. 校验玩家 Actor 在线态，清理座位托管并在退房时解除房间绑定
        if (!playerActor.hasState()) {
            return GameFishSeatLeaveSettleAnswer.newBuilder().setOk(false).build()
        }
        val playerActorState = playerActor.state
        if (playerActorState.activeGameType == GameType.GameFishing && playerActorState.roomId == gameFishSeatLeaveSettleAsk.roomId) {
            playerActorState.fishSeat = -1
            playerActorState.fishEscrowBullets = 0L
            if (gameFishSeatLeaveSettleAsk.leftRoom) {
                playerActorState.roomId = null
                playerActorState.roomNodeId = null
                playerActorState.activeGameType = GameType.GameUnknown
            }
        }

        // 2. 组装本场战报统计并调用共用结清逻辑归还余弹与收益
        val sessionStats = FishRoomSessionStats.newBuilder()
            .setTierId(gameFishSeatLeaveSettleAsk.tierId)
            .setTierName(gameFishSeatLeaveSettleAsk.tierName)
            .setBulletsFired(gameFishSeatLeaveSettleAsk.sessionBulletsFired)
            .setFishCaught(gameFishSeatLeaveSettleAsk.sessionFishCaught)
            .setBossCaught(gameFishSeatLeaveSettleAsk.sessionBossCaught)
            .setBeansEarned(gameFishSeatLeaveSettleAsk.sessionBeansEarned)
            .build()

        applySeatLeaveSettlement(
            playerActorState = playerActorState,
            roomId = gameFishSeatLeaveSettleAsk.roomId,
            reason = gameFishSeatLeaveSettleAsk.reason,
            returnedBullets = gameFishSeatLeaveSettleAsk.returnedBullets,
            pendingBeans = gameFishSeatLeaveSettleAsk.pendingBeans,
            pendingCaught = gameFishSeatLeaveSettleAsk.pendingCaught,
            pendingBossCaught = gameFishSeatLeaveSettleAsk.pendingBossCaught,
            pendingBulletsFired = gameFishSeatLeaveSettleAsk.pendingBulletsFired,
            pendingMaxSingleReward = gameFishSeatLeaveSettleAsk.pendingMaxSingleReward,
            sessionStats = sessionStats,
            happenedAtMillis = gameFishSeatLeaveSettleAsk.happenedAtMillis,
        )

        // 3. 返回结算后的最新子弹与豆子余额
        return GameFishSeatLeaveSettleAnswer.newBuilder()
            .setOk(true)
            .setCurrentBullets(playerActorState.dbPlayer.fishBullets)
            .setCurrentBeans(playerActorState.dbPlayer.beans)
            .build()
    }

    /*
     功能：玩家已离线（如 30 秒断线超时或停服）时将剩余托管子弹与未入账收益安全写回 MongoDB 并刷新豆子榜与任务。
     */
    suspend fun applyOfflineSeatLeaveSettle(gameFishSeatLeaveSettleAsk: GameFishSeatLeaveSettleAsk): GameFishSeatLeaveSettleAnswer {
        // 1. 从 MongoDB 加载离线玩家档案
        val storedPlayer = Db.dbPlayer.findOne(gameFishSeatLeaveSettleAsk.playerId)
        if (storedPlayer == null) {
            logger.warn { "离线捕鱼离座结清找不到玩家文档: playerId=${gameFishSeatLeaveSettleAsk.playerId}" }
            return GameFishSeatLeaveSettleAnswer.newBuilder().setOk(false).build()
        }
        // 2. 退还托管余弹、合并未结清捕鱼收益与离线任务进度并持久化
        val baseUpdated = applyRewardStatsToProfile(
            profile = storedPlayer,
            returnedBullets = gameFishSeatLeaveSettleAsk.returnedBullets,
            beansEarned = gameFishSeatLeaveSettleAsk.pendingBeans,
            caughtCount = gameFishSeatLeaveSettleAsk.pendingCaught,
            bossCaughtCount = gameFishSeatLeaveSettleAsk.pendingBossCaught,
            bulletsFired = gameFishSeatLeaveSettleAsk.pendingBulletsFired,
            maxSingleReward = gameFishSeatLeaveSettleAsk.pendingMaxSingleReward,
        )
        val settledPlayer = taskService.recordOfflineFishCaught(
            profile = baseUpdated,
            caughtCount = gameFishSeatLeaveSettleAsk.pendingCaught,
            bossCaughtCount = gameFishSeatLeaveSettleAsk.pendingBossCaught,
            earnedBeans = gameFishSeatLeaveSettleAsk.pendingBeans,
            happenedAtMillis = gameFishSeatLeaveSettleAsk.happenedAtMillis,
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
            "离线捕鱼离座退弹结清完成: playerId=${gameFishSeatLeaveSettleAsk.playerId}, returnedBullets=${gameFishSeatLeaveSettleAsk.returnedBullets}, pendingBeans=${gameFishSeatLeaveSettleAsk.pendingBeans}, reason=${gameFishSeatLeaveSettleAsk.reason}"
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
        playerActorState: PlayerActorState,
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
        playerActorState.dbPlayer = applyRewardStatsToProfile(
            profile = playerActorState.dbPlayer,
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
                    playerActorState = playerActorState,
                    caughtCount = pendingCaught,
                    bossCaughtCount = pendingBossCaught,
                    earnedBeans = pendingBeans,
                    happenedAtMillis = if (happenedAtMillis > 0L) happenedAtMillis else GameClock.nowMillis(),
                ),
            )
        }

        // 2. 立即存盘并同步排行榜、Center 玩家摘要及客户端资产
        playerService.saveChangedProfile(playerActorState)
        rankService.syncPlayerRank(playerActorState.dbPlayer)
        playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        playerService.postPlayerInfoSync(playerActorState)

        // 3. 向客户端推送本场捕鱼结算战报
        playerService.postToClient(
            playerActorState,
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
                .setCurrentBullets(playerActorState.dbPlayer.fishBullets)
                .setCurrentBeans(playerActorState.dbPlayer.beans)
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
