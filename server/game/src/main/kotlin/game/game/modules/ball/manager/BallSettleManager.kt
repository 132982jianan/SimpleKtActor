package game.game.modules.ball.manager

import game.common.modules.ball.config.BallConfigModule
import game.common.modules.event.EventService
import game.common.modules.item.config.ItemConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.event.model.PlayerBallStatsEventData
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.item.ItemService
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.rank.RankService
import game.proto.BallGameOverPush
import game.proto.GameType
import game.rpc.proto.GameBallSettleAnswer
import game.rpc.proto.GameBallSettleAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：Game 侧球球大作战在线终局结算入账管理器（统一道具发放豆子与宝箱、刷新双榜、更新战绩、触发任务与停服退费）。
 */
object BallSettleManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：在 PlayerActor 邮箱内串行执行球球在线终局结算或异常停服退费，下发 BallGameOverPush。
     */
    suspend fun applyOnlineSettlement(playerActor: PlayerActor, gameBallSettleAsk: GameBallSettleAsk): GameBallSettleAnswer {
        // 1. 校验玩家 Actor 在线态，并清理当前球球房间绑定关系
        if (!playerActor.hasState()) {
            return GameBallSettleAnswer.newBuilder().setOnline(false).setOk(false).build()
        }
        val playerActorState = playerActor.state
        if (playerActorState.activeGameType == GameType.GameBall && playerActorState.roomId == gameBallSettleAsk.roomId) {
            playerActorState.activeGameType = GameType.GameUnknown
            playerActorState.roomId = null
            playerActorState.roomNodeId = null
        }

        // 2. 若为异常停服退费分支，直接退回门票豆与开局质量加成并同步资产
        // 异常停服退费分支
        if (gameBallSettleAsk.refundEntryFee) {
            if (gameBallSettleAsk.refundBeans > 0L) {
                itemService.addItems(playerActorState, mapOf(ItemConfigModule.ITEM_BEANS to gameBallSettleAsk.refundBeans))
            }
            if (gameBallSettleAsk.refundBoostMass > 0) {
                itemService.restorePendingBallBoost(playerActorState, gameBallSettleAsk.refundBoostMass)
            }
            playerService.postPlayerInfoSync(playerActorState)
            playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
            rankService.syncPlayerRank(playerActorState.dbPlayer)
            return GameBallSettleAnswer.newBuilder()
                .setOnline(true)
                .setOk(true)
                .setNewBeans(playerActorState.dbPlayer.beans)
                .setNewScore(playerActorState.dbPlayer.score)
                .build()
        }

        // 3. 计算免费场每日领奖上限并核定本局实际可发放的豆子与掉落道具
        val tierConfig = BallConfigModule.getTierById(gameBallSettleAsk.tierId)
        val today = GameClock.today()
        var actualRewardBeans = gameBallSettleAsk.rewardBeans.coerceAtLeast(0L)
        var actualRewardItemId = gameBallSettleAsk.rewardItemId
        var actualRewardItemCount = gameBallSettleAsk.rewardItemCount.coerceAtLeast(0L)
        var freeLimitReached = false
        var updatedFreeDay = playerActorState.dbPlayer.ballFreeRewardDay
        var updatedFreeCount = if (updatedFreeDay == today) playerActorState.dbPlayer.ballFreeRewardCount else 0

        if (tierConfig != null && tierConfig.freeDailyReward) {
            if (updatedFreeCount >= BallConfigModule.freeDailyRewardLimit) {
                actualRewardBeans = 0L
                actualRewardItemId = 0
                actualRewardItemCount = 0L
                freeLimitReached = true
            } else if (actualRewardBeans > 0L || actualRewardItemId > 0) {
                updatedFreeDay = today
                updatedFreeCount++
            }
        }

        // 4. 通过统一道具系统发放本局奖励并累计积分与球球战绩统计
        // 通过统一道具系统发放本局全部奖励（欢乐豆 + 掉落宝箱）
        val rewardMap = linkedMapOf<Int, Long>()
        if (actualRewardBeans > 0L) {
            rewardMap[ItemConfigModule.ITEM_BEANS] = actualRewardBeans
        }
        if (actualRewardItemId > 0 && actualRewardItemCount > 0L) {
            rewardMap[actualRewardItemId] = (rewardMap[actualRewardItemId] ?: 0L) + actualRewardItemCount
        }
        if (rewardMap.isNotEmpty()) {
            itemService.addItems(playerActorState, rewardMap)
        }

        val oldStats = playerActorState.dbPlayer.ballStats
        val newScore = (playerActorState.dbPlayer.score + gameBallSettleAsk.scoreDelta).coerceAtLeast(0)
        val newStats = oldStats.copy(
            games = oldStats.games + 1,
            firstPlaceCount = oldStats.firstPlaceCount + if (gameBallSettleAsk.rank == 1) 1 else 0,
            top3Count = oldStats.top3Count + if (gameBallSettleAsk.rank in 1..3) 1 else 0,
            totalKills = oldStats.totalKills + gameBallSettleAsk.killCount.coerceAtLeast(0),
            bestMass = maxOf(oldStats.bestMass, gameBallSettleAsk.maxMass),
            totalFoodsEaten = oldStats.totalFoodsEaten + gameBallSettleAsk.foodCount.coerceAtLeast(0).toLong(),
        )

        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            score = newScore,
            ballStats = newStats,
            ballFreeRewardDay = updatedFreeDay,
            ballFreeRewardCount = updatedFreeCount,
        )

        // 5. 派发跨玩法对局与球球专属战绩任务事件，并同步资产、排行榜与终局推送
        // 触发统一跨玩法对局任务与球球专属战绩任务事件
        val nowMillis = GameClock.nowMillis()
        eventService.sendEventData(
            PlayerGameSettledEventData.fromBall(playerActorState, gameBallSettleAsk, nowMillis),
        ) { listenerClass, exception ->
            logger.error(exception) { "球球结算触发通用任务监听异常: playerId=${playerActorState.playerId}, listener=${listenerClass.name}" }
        }
        val top3Increment = if (gameBallSettleAsk.rank in 1..3) 1 else 0
        if (gameBallSettleAsk.killCount > 0 || top3Increment > 0) {
            eventService.sendEventData(
                PlayerBallStatsEventData(
                    playerActorState = playerActorState,
                    killCount = gameBallSettleAsk.killCount.coerceAtLeast(0),
                    top3Count = top3Increment,
                    eventTimeMillis = gameBallSettleAsk.endedAtMillis.takeIf { it > 0L } ?: nowMillis,
                ),
            ) { listenerClass, exception ->
                logger.error(exception) { "球球战绩触发专属任务监听异常: playerId=${playerActorState.playerId}, listener=${listenerClass.name}" }
            }
        }

        playerService.postPlayerInfoSync(playerActorState)
        playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        rankService.syncPlayerRank(playerActorState.dbPlayer)

        playerService.postToClient(
            playerActorState,
            BallGameOverPush.newBuilder()
                .setRoomId(gameBallSettleAsk.roomId)
                .setTierId(gameBallSettleAsk.tierId)
                .setTierName(gameBallSettleAsk.tierName)
                .setMyRank(gameBallSettleAsk.rank)
                .setTotalPlayers(gameBallSettleAsk.totalPlayers)
                .setFinalMass(gameBallSettleAsk.finalMass)
                .setMaxMass(gameBallSettleAsk.maxMass)
                .setKillCount(gameBallSettleAsk.killCount)
                .setFoodCount(gameBallSettleAsk.foodCount)
                .setRewardBeans(actualRewardBeans)
                .setScoreDelta(gameBallSettleAsk.scoreDelta)
                .setRewardItemId(actualRewardItemId)
                .setRewardItemCount(actualRewardItemCount)
                .setNewBeans(playerActorState.dbPlayer.beans)
                .setNewScore(playerActorState.dbPlayer.score)
                .setFreeRewardLimitReached(freeLimitReached)
                .addAllFinalTopRanks(gameBallSettleAsk.finalTopRanksList)
                .build(),
        )

        return GameBallSettleAnswer.newBuilder()
            .setOnline(true)
            .setOk(true)
            .setNewBeans(playerActorState.dbPlayer.beans)
            .setNewScore(playerActorState.dbPlayer.score)
            .build()
    }
}
