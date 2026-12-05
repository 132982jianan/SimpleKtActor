package game.game.modules.ddz.manager

import game.common.actor.Actor
import game.common.db.DbPlayer
import game.common.db.model.DdzPlayerStats
import game.common.modules.event.EventService
import game.common.mongo.Db
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.common.xls.EGameType
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.model.PlayerActorId
import game.game.modules.rank.RankService
import game.game.modules.task.TaskService
import game.proto.GameType
import game.rpc.proto.CenterUpdateBriefAsk
import game.rpc.proto.GameDdzSettleAnswer
import game.rpc.proto.GameDdzSettleAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：斗地主终局在线/离线两阶段结算管理器（带防负豆保护、DdzPlayerStats 更新、双榜同步与任务事件触发）。
 */
object DdzSettleManager : IService {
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
     功能：在在线玩家 PlayerActor 邮箱内串行执行斗地主实扣/入账、积分与战绩更新。
     */
    suspend fun applyOnlineDdzSettlement(
        actor: Actor<PlayerActorId, Player>,
        req: GameDdzSettleAsk,
    ): GameDdzSettleAnswer {
        if (!actor.hasState()) {
            return GameDdzSettleAnswer.newBuilder().setOk(false).build()
        }
        val state = actor.state
        if (state.roomId == req.roomId && state.activeGameType == GameType.GameDdz) {
            state.roomId = null
            state.roomNodeId = null
            state.activeGameType = GameType.GameUnknown
        }
        if (state.matchingGameType == GameType.GameDdz) {
            state.matchingGameType = GameType.GameUnknown
            state.matchingTierId = 0
        }

        val (settledPlayer, actualDelta, bankrupt) = computeSettledProfile(state.dbPlayer, req)
        state.dbPlayer = settledPlayer

        eventService.sendEventData(
            PlayerGameSettledEventData(
                player = state,
                gameType = EGameType.ddz,
                replayId = req.replayId,
                endedAtMillis = req.endedAtMillis,
                outcome = if (req.won) 1 else 2,
                eligible = req.replayId > 0L && req.endedAtMillis > 0L,
                nowMillis = GameClock.nowMillis(),
            ),
        )

        val latestPlayer = state.dbPlayer
        rankService.syncPlayerRank(latestPlayer)
        playerService.postCenterUpdatePlayerBrief(latestPlayer, online = true)
        playerService.postPlayerInfoSync(state)

        return GameDdzSettleAnswer.newBuilder()
            .setOk(true)
            .setActualBeansDelta(actualDelta)
            .setNewBeans(latestPlayer.beans)
            .setNewScore(latestPlayer.score)
            .setBankrupt(bankrupt)
            .build()
    }

    /*
     功能：离线玩家斗地主结算兜底落库，保持与在线完全一致的防负豆、战绩、榜单与任务逻辑。
     */
    suspend fun applyOfflineDdzSettlement(req: GameDdzSettleAsk): GameDdzSettleAnswer {
        val storedPlayer = Db.dbPlayer.findOne(req.playerId)
        if (storedPlayer == null) {
            logger.warn { "离线斗地主结算找不到玩家文档: playerId=${req.playerId}" }
            return GameDdzSettleAnswer.newBuilder().setOk(false).build()
        }

        val (baseSettledPlayer, actualDelta, bankrupt) = computeSettledProfile(storedPlayer, req)
        val settledPlayer = taskService.recordOfflineDdzSettlement(baseSettledPlayer, req)
        Db.dbPlayer.replace(settledPlayer)
        rankService.syncPlayerRank(settledPlayer)

        Cluster.postCenter { stub ->
            stub.updatePlayerBrief(
                CenterUpdateBriefAsk.newBuilder()
                    .setBrief(settledPlayer.toBrief(online = false))
                    .build(),
            )
        }
        return GameDdzSettleAnswer.newBuilder()
            .setOk(true)
            .setActualBeansDelta(actualDelta)
            .setNewBeans(settledPlayer.beans)
            .setNewScore(settledPlayer.score)
            .setBankrupt(bankrupt)
            .build()
    }

    private fun computeSettledProfile(
        playerBefore: DbPlayer,
        req: GameDdzSettleAsk,
    ): Triple<DbPlayer, Long, Boolean> {
        val currentBeans = playerBefore.beans
        val plannedDelta = req.plannedBeansDelta
        val actualDelta: Long
        val bankrupt: Boolean
        if (plannedDelta < 0L) {
            val plannedDeduct = -plannedDelta
            val actualDeduct = minOf(currentBeans.coerceAtLeast(0L), plannedDeduct)
            actualDelta = -actualDeduct
            bankrupt = actualDeduct < plannedDeduct
        } else {
            actualDelta = plannedDelta
            bankrupt = false
        }

        val newBeans = (currentBeans + actualDelta).coerceAtLeast(0L)
        val newScore = (playerBefore.score + req.scoreDelta).coerceAtLeast(0)
        val updatedStats = updateDdzStats(playerBefore.ddzStats, req)
        val updatedProfile = playerBefore.copy(
            beans = newBeans,
            score = newScore,
            ddzStats = updatedStats,
        )
        return Triple(updatedProfile, actualDelta, bankrupt)
    }

    private fun updateDdzStats(stats: DdzPlayerStats, req: GameDdzSettleAsk): DdzPlayerStats {
        return stats.copy(
            wins = if (req.won) stats.wins + 1 else stats.wins,
            losses = if (!req.won) stats.losses + 1 else stats.losses,
            landlordWins = if (req.isLandlord && req.won) stats.landlordWins + 1 else stats.landlordWins,
            landlordGames = if (req.isLandlord) stats.landlordGames + 1 else stats.landlordGames,
            farmerWins = if (!req.isLandlord && req.won) stats.farmerWins + 1 else stats.farmerWins,
            farmerGames = if (!req.isLandlord) stats.farmerGames + 1 else stats.farmerGames,
            springCount = if (req.springTriggered) stats.springCount + 1 else stats.springCount,
            maxMultiplier = maxOf(stats.maxMultiplier, req.finalMultiplier),
        )
    }
}
