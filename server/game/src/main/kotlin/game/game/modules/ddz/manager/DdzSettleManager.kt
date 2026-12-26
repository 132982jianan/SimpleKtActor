package game.game.modules.ddz.manager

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
import game.game.modules.player.actor.PlayerActor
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
        playerActor: PlayerActor,
        gameDdzSettleAsk: GameDdzSettleAsk,
    ): GameDdzSettleAnswer {
        // 1. 校验玩家 Actor 在线态，清理斗地主房间绑定与排队标记
        if (!playerActor.hasState()) {
            return GameDdzSettleAnswer.newBuilder().setOk(false).build()
        }
        val playerActorState = playerActor.state
        if (playerActorState.roomId == gameDdzSettleAsk.roomId && playerActorState.activeGameType == GameType.GameDdz) {
            playerActorState.roomId = null
            playerActorState.roomNodeId = null
            playerActorState.activeGameType = GameType.GameUnknown
        }
        if (playerActorState.matchingGameType == GameType.GameDdz) {
            playerActorState.matchingGameType = GameType.GameUnknown
            playerActorState.matchingTierId = 0
        }

        // 2. 计算防负豆结算后的档案并派发对局结算任务事件
        val (settledPlayer, actualDelta, bankrupt) = computeSettledProfile(playerActorState.dbPlayer, gameDdzSettleAsk)
        playerActorState.dbPlayer = settledPlayer

        eventService.sendEventData(
            PlayerGameSettledEventData(
                playerActorState = playerActorState,
                gameType = EGameType.ddz,
                replayId = gameDdzSettleAsk.replayId,
                endedAtMillis = gameDdzSettleAsk.endedAtMillis,
                outcome = if (gameDdzSettleAsk.won) 1 else 2,
                eligible = gameDdzSettleAsk.replayId > 0L && gameDdzSettleAsk.endedAtMillis > 0L,
                nowMillis = GameClock.nowMillis(),
            ),
        )

        // 3. 同步排行榜、Center 玩家摘要及客户端资产，返回实际结算结果
        val latestPlayer = playerActorState.dbPlayer
        rankService.syncPlayerRank(latestPlayer)
        playerService.postCenterUpdatePlayerBrief(latestPlayer, online = true)
        playerService.postPlayerInfoSync(playerActorState)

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
    suspend fun applyOfflineDdzSettlement(gameDdzSettleAsk: GameDdzSettleAsk): GameDdzSettleAnswer {
        // 1. 从 MongoDB 加载离线玩家档案
        val storedPlayer = Db.dbPlayer.findOne(gameDdzSettleAsk.playerId)
        if (storedPlayer == null) {
            logger.warn { "离线斗地主结算找不到玩家文档: playerId=${gameDdzSettleAsk.playerId}" }
            return GameDdzSettleAnswer.newBuilder().setOk(false).build()
        }

        // 2. 计算结算档案、补记离线任务进度并持久化至数据库
        val (baseSettledPlayer, actualDelta, bankrupt) = computeSettledProfile(storedPlayer, gameDdzSettleAsk)
        val settledPlayer = taskService.recordOfflineDdzSettlement(baseSettledPlayer, gameDdzSettleAsk)
        Db.dbPlayer.replace(settledPlayer)
        // 3. 刷新排行榜与 Center 离线玩家摘要后返回实际结算结果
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
        gameDdzSettleAsk: GameDdzSettleAsk,
    ): Triple<DbPlayer, Long, Boolean> {
        // 1. 按当前余额执行防负豆保护，计算实际豆子变动量与破产标记
        val currentBeans = playerBefore.beans
        val plannedDelta = gameDdzSettleAsk.plannedBeansDelta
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

        // 2. 更新结算后的豆子余额、积分与斗地主战绩统计
        val newBeans = (currentBeans + actualDelta).coerceAtLeast(0L)
        val newScore = (playerBefore.score + gameDdzSettleAsk.scoreDelta).coerceAtLeast(0)
        val updatedStats = updateDdzStats(playerBefore.ddzStats, gameDdzSettleAsk)
        val updatedProfile = playerBefore.withBeans(newBeans).copy(
            score = newScore,
            ddzStats = updatedStats,
        )
        return Triple(updatedProfile, actualDelta, bankrupt)
    }

    private fun updateDdzStats(ddzPlayerStats: DdzPlayerStats, gameDdzSettleAsk: GameDdzSettleAsk): DdzPlayerStats {
        return ddzPlayerStats.copy(
            wins = if (gameDdzSettleAsk.won) ddzPlayerStats.wins + 1 else ddzPlayerStats.wins,
            losses = if (!gameDdzSettleAsk.won) ddzPlayerStats.losses + 1 else ddzPlayerStats.losses,
            landlordWins = if (gameDdzSettleAsk.isLandlord && gameDdzSettleAsk.won) ddzPlayerStats.landlordWins + 1 else ddzPlayerStats.landlordWins,
            landlordGames = if (gameDdzSettleAsk.isLandlord) ddzPlayerStats.landlordGames + 1 else ddzPlayerStats.landlordGames,
            farmerWins = if (!gameDdzSettleAsk.isLandlord && gameDdzSettleAsk.won) ddzPlayerStats.farmerWins + 1 else ddzPlayerStats.farmerWins,
            farmerGames = if (!gameDdzSettleAsk.isLandlord) ddzPlayerStats.farmerGames + 1 else ddzPlayerStats.farmerGames,
            springCount = if (gameDdzSettleAsk.springTriggered) ddzPlayerStats.springCount + 1 else ddzPlayerStats.springCount,
            maxMultiplier = maxOf(ddzPlayerStats.maxMultiplier, gameDdzSettleAsk.finalMultiplier),
        )
    }
}
