package game.game.modules.mj.manager

import game.common.db.DbPlayer
import game.common.db.model.MjPlayerStats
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
import game.rpc.proto.GameMjSettleAnswer
import game.rpc.proto.GameMjSettleAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：经典大众麻将终局在线/离线两阶段结算管理器（带防负豆保护、MjPlayerStats 更新、双榜同步与任务事件触发）。
 */
object MjSettleManager : IService {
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
     功能：在在线玩家 PlayerActor 邮箱内串行执行麻将实扣/入账、积分与战绩更新。
     */
    suspend fun applyOnlineMjSettlement(
        playerActor: PlayerActor,
        gameMjSettleAsk: GameMjSettleAsk,
    ): GameMjSettleAnswer {
        // 1. 校验在线 Actor 状态并清理当前麻将房间与排队绑定
        if (!playerActor.hasState()) {
            return GameMjSettleAnswer.newBuilder().setOk(false).build()
        }
        val playerActorState = playerActor.state
        if (playerActorState.roomId == gameMjSettleAsk.roomId && playerActorState.activeGameType == GameType.GameMahjong) {
            playerActorState.roomId = null
            playerActorState.roomNodeId = null
            playerActorState.activeGameType = GameType.GameUnknown
        }
        if (playerActorState.matchingGameType == GameType.GameMahjong) {
            playerActorState.matchingGameType = GameType.GameUnknown
            playerActorState.matchingTierId = 0
        }

        // 2. 计算防负豆后的资产/积分/战绩并更新内存档案
        val (settledPlayer, actualDelta, bankrupt) = computeSettledProfile(playerActorState.dbPlayer, gameMjSettleAsk)
        playerActorState.dbPlayer = settledPlayer

        // 3. 派发对局结算事件驱动任务系统计数更新
        eventService.sendEventData(
            PlayerGameSettledEventData(
                playerActorState = playerActorState,
                gameType = EGameType.mahjong,
                replayId = gameMjSettleAsk.replayId,
                endedAtMillis = gameMjSettleAsk.endedAtMillis,
                outcome = gameMjSettleAsk.outcome,
                eligible = gameMjSettleAsk.replayId > 0L && gameMjSettleAsk.endedAtMillis > 0L,
                nowMillis = GameClock.nowMillis(),
            ),
        )

        // 4. 同步排行榜、Center 玩家摘要及客户端资产信息，并返回实结算结果
        val latestPlayer = playerActorState.dbPlayer
        rankService.syncPlayerRank(latestPlayer)
        playerService.postCenterUpdatePlayerBrief(latestPlayer, online = true)
        playerService.postPlayerInfoSync(playerActorState)

        return GameMjSettleAnswer.newBuilder()
            .setOk(true)
            .setActualBeansDelta(actualDelta)
            .setNewBeans(latestPlayer.beans)
            .setNewScore(latestPlayer.score)
            .setBankrupt(bankrupt)
            .build()
    }

    /*
     功能：离线玩家麻将结算兜底落库，保持与在线完全一致的防负豆、战绩、榜单与任务逻辑。
     */
    suspend fun applyOfflineMjSettlement(gameMjSettleAsk: GameMjSettleAsk): GameMjSettleAnswer {
        // 1. 从数据库加载离线玩家档案
        val storedPlayer = Db.dbPlayer.findOne(gameMjSettleAsk.playerId)
        if (storedPlayer == null) {
            logger.warn { "离线麻将结算找不到玩家文档: playerId=${gameMjSettleAsk.playerId}" }
            return GameMjSettleAnswer.newBuilder().setOk(false).build()
        }

        // 2. 计算结算档案、叠加离线任务进度并持久化落库
        val (baseSettledPlayer, actualDelta, bankrupt) = computeSettledProfile(storedPlayer, gameMjSettleAsk)
        val settledPlayer = taskService.recordOfflineMjSettlement(baseSettledPlayer, gameMjSettleAsk)
        Db.dbPlayer.replace(settledPlayer)
        rankService.syncPlayerRank(settledPlayer)

        // 3. 通知 Center 刷新离线摘要并返回结算回包
        Cluster.postCenter { stub ->
            stub.updatePlayerBrief(
                CenterUpdateBriefAsk.newBuilder()
                    .setBrief(settledPlayer.toBrief(online = false))
                    .build(),
            )
        }
        return GameMjSettleAnswer.newBuilder()
            .setOk(true)
            .setActualBeansDelta(actualDelta)
            .setNewBeans(settledPlayer.beans)
            .setNewScore(settledPlayer.score)
            .setBankrupt(bankrupt)
            .build()
    }

    private fun computeSettledProfile(
        playerBefore: DbPlayer,
        gameMjSettleAsk: GameMjSettleAsk,
    ): Triple<DbPlayer, Long, Boolean> {
        // 1. 按防负豆规则计算实际欢乐豆增减与是否触发破产
        val currentBeans = playerBefore.beans
        val plannedDelta = gameMjSettleAsk.plannedBeansDelta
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

        // 2. 计算新欢乐豆、新积分与麻将战绩统计并生成新档案快照
        val newBeans = (currentBeans + actualDelta).coerceAtLeast(0L)
        val newScore = (playerBefore.score + gameMjSettleAsk.scoreDelta).coerceAtLeast(0)
        val updatedStats = updateMjStats(playerBefore.mjStats, gameMjSettleAsk)
        val updatedProfile = playerBefore.withBeans(newBeans).copy(
            score = newScore,
            mjStats = updatedStats,
        )
        return Triple(updatedProfile, actualDelta, bankrupt)
    }

    private fun updateMjStats(mjPlayerStats: MjPlayerStats, gameMjSettleAsk: GameMjSettleAsk): MjPlayerStats {
        return mjPlayerStats.copy(
            wins = if (gameMjSettleAsk.outcome == 1) mjPlayerStats.wins + 1 else mjPlayerStats.wins,
            losses = if (gameMjSettleAsk.outcome == 2) mjPlayerStats.losses + 1 else mjPlayerStats.losses,
            draws = if (gameMjSettleAsk.outcome == 3) mjPlayerStats.draws + 1 else mjPlayerStats.draws,
            zimoWins = if (gameMjSettleAsk.zimoWin) mjPlayerStats.zimoWins + 1 else mjPlayerStats.zimoWins,
            dianpaoWins = if (gameMjSettleAsk.dianpaoWin) mjPlayerStats.dianpaoWins + 1 else mjPlayerStats.dianpaoWins,
            dianpaoCount = if (gameMjSettleAsk.isDianpaoLoser) mjPlayerStats.dianpaoCount + 1 else mjPlayerStats.dianpaoCount,
            maxFan = maxOf(mjPlayerStats.maxFan, gameMjSettleAsk.totalFan),
            maxMultiplier = maxOf(mjPlayerStats.maxMultiplier, gameMjSettleAsk.finalMultiplier),
        )
    }
}
