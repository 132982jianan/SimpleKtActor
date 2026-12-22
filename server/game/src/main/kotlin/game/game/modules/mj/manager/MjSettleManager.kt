package game.game.modules.mj.manager

import game.common.actor.Actor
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
import game.game.modules.player.model.Player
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
        actor: PlayerActor,
        req: GameMjSettleAsk,
    ): GameMjSettleAnswer {
        // 1. 校验在线 Actor 状态并清理当前麻将房间与排队绑定
        if (!actor.hasState()) {
            return GameMjSettleAnswer.newBuilder().setOk(false).build()
        }
        val state = actor.state.player
        if (state.roomId == req.roomId && state.activeGameType == GameType.GameMahjong) {
            state.roomId = null
            state.roomNodeId = null
            state.activeGameType = GameType.GameUnknown
        }
        if (state.matchingGameType == GameType.GameMahjong) {
            state.matchingGameType = GameType.GameUnknown
            state.matchingTierId = 0
        }

        // 2. 计算防负豆后的资产/积分/战绩并更新内存档案
        val (settledPlayer, actualDelta, bankrupt) = computeSettledProfile(state.dbPlayer, req)
        state.dbPlayer = settledPlayer

        // 3. 派发对局结算事件驱动任务系统计数更新
        eventService.sendEventData(
            PlayerGameSettledEventData(
                player = state,
                gameType = EGameType.mahjong,
                replayId = req.replayId,
                endedAtMillis = req.endedAtMillis,
                outcome = req.outcome,
                eligible = req.replayId > 0L && req.endedAtMillis > 0L,
                nowMillis = GameClock.nowMillis(),
            ),
        )

        // 4. 同步排行榜、Center 玩家摘要及客户端资产信息，并返回实结算结果
        val latestPlayer = state.dbPlayer
        rankService.syncPlayerRank(latestPlayer)
        playerService.postCenterUpdatePlayerBrief(latestPlayer, online = true)
        playerService.postPlayerInfoSync(state)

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
    suspend fun applyOfflineMjSettlement(req: GameMjSettleAsk): GameMjSettleAnswer {
        // 1. 从数据库加载离线玩家档案
        val storedPlayer = Db.dbPlayer.findOne(req.playerId)
        if (storedPlayer == null) {
            logger.warn { "离线麻将结算找不到玩家文档: playerId=${req.playerId}" }
            return GameMjSettleAnswer.newBuilder().setOk(false).build()
        }

        // 2. 计算结算档案、叠加离线任务进度并持久化落库
        val (baseSettledPlayer, actualDelta, bankrupt) = computeSettledProfile(storedPlayer, req)
        val settledPlayer = taskService.recordOfflineMjSettlement(baseSettledPlayer, req)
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
        req: GameMjSettleAsk,
    ): Triple<DbPlayer, Long, Boolean> {
        // 1. 按防负豆规则计算实际欢乐豆增减与是否触发破产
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

        // 2. 计算新欢乐豆、新积分与麻将战绩统计并生成新档案快照
        val newBeans = (currentBeans + actualDelta).coerceAtLeast(0L)
        val newScore = (playerBefore.score + req.scoreDelta).coerceAtLeast(0)
        val updatedStats = updateMjStats(playerBefore.mjStats, req)
        val updatedProfile = playerBefore.withBeans(newBeans).copy(
            score = newScore,
            mjStats = updatedStats,
        )
        return Triple(updatedProfile, actualDelta, bankrupt)
    }

    private fun updateMjStats(stats: MjPlayerStats, req: GameMjSettleAsk): MjPlayerStats {
        return stats.copy(
            wins = if (req.outcome == 1) stats.wins + 1 else stats.wins,
            losses = if (req.outcome == 2) stats.losses + 1 else stats.losses,
            draws = if (req.outcome == 3) stats.draws + 1 else stats.draws,
            zimoWins = if (req.zimoWin) stats.zimoWins + 1 else stats.zimoWins,
            dianpaoWins = if (req.dianpaoWin) stats.dianpaoWins + 1 else stats.dianpaoWins,
            dianpaoCount = if (req.isDianpaoLoser) stats.dianpaoCount + 1 else stats.dianpaoCount,
            maxFan = maxOf(stats.maxFan, req.totalFan),
            maxMultiplier = maxOf(stats.maxMultiplier, req.finalMultiplier),
        )
    }
}
