package game.game.modules.moba.manager

import game.common.actor.Actor
import game.common.db.DbPlayer
import game.common.db.model.MobaPlayerStats
import game.common.modules.event.EventService
import game.common.modules.moba.config.MobaConfigModule
import game.common.mongo.Db
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.common.xls.EGameType
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.event.model.PlayerMobaStatsEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.actor.PlayerActor
import game.game.modules.rank.RankService
import game.game.modules.task.TaskService
import game.proto.GameType
import game.proto.MobaEndReason
import game.proto.MobaModeType
import game.rpc.proto.CenterUpdateBriefAsk
import game.rpc.proto.GameMobaSettleAnswer
import game.rpc.proto.GameMobaSettleAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：英雄峡谷终局在线/离线结算管理器（三模式差异化经济、人机每日奖豆防回拨、双榜刷新、战绩更新与任务事件派发）。
 */
object MobaSettleManager : IService {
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
     功能：在在线 PlayerActor 邮箱内串行执行英雄峡谷终局结算（豆子/积分/战绩/任务/双榜）。
     */
    suspend fun applyOnlineMobaSettlement(
        actor: PlayerActor,
        req: GameMobaSettleAsk,
    ): GameMobaSettleAnswer {
        // 1. 校验 Actor 状态并解除当前 MOBA 房间与排队绑定
        if (!actor.hasState()) {
            return GameMobaSettleAnswer.newBuilder().setOk(false).build()
        }
        val state = actor.state.player
        if (state.roomId == req.roomId && state.activeGameType == GameType.GameMoba) {
            state.roomId = null
            state.roomNodeId = null
            state.activeGameType = GameType.GameUnknown
        }
        if (state.matchingGameType == GameType.GameMoba) {
            state.matchingGameType = GameType.GameUnknown
            state.matchingTierId = 0
        }

        // 2. 按模式经济规则计算新档案并写回内存状态
        val (settledPlayer, beansDelta, scoreDelta) = computeSettledProfile(state.dbPlayer, req)
        state.dbPlayer = settledPlayer

        // 3. 满足防刷条件且非退费中止时，派发对局结算与击杀推塔任务事件
        val nowMillis = GameClock.nowMillis()
        val eligible = isTaskEligible(req)
        if (eligible && !req.refundEntryFee) {
            eventService.sendEventData(
                PlayerGameSettledEventData(
                    player = state,
                    gameType = EGameType.moba,
                    replayId = req.replayId,
                    endedAtMillis = req.endedAtMillis,
                    outcome = if (req.won) 1 else 2,
                    eligible = true,
                    nowMillis = nowMillis,
                ),
            )
            if (req.kills + req.assists > 0 || req.towersDestroyed > 0) {
                eventService.sendEventData(
                    PlayerMobaStatsEventData(
                        player = state,
                        killAssistCount = req.kills + req.assists,
                        towersDestroyed = req.towersDestroyed,
                        happenedAtMillis = req.endedAtMillis,
                    ),
                )
            }
        }

        // 4. 刷新排行榜、Center 玩家摘要及客户端资产，并返回实结算回包
        val latestPlayer = state.dbPlayer
        if (beansDelta != 0L || scoreDelta != 0) {
            rankService.syncPlayerRank(latestPlayer)
        }
        playerService.postCenterUpdatePlayerBrief(latestPlayer, online = true)
        playerService.postPlayerInfoSync(state)

        return GameMobaSettleAnswer.newBuilder()
            .setOk(true)
            .setBeansDelta(beansDelta)
            .setScoreDelta(scoreDelta)
            .setNewBeans(latestPlayer.beans)
            .setNewScore(latestPlayer.score)
            .build()
    }

    /*
     功能：离线玩家英雄峡谷终局结算兜底落库，保持与在线完全一致的经济、战绩、双榜与任务逻辑。
     */
    suspend fun applyOfflineMobaSettlement(req: GameMobaSettleAsk): GameMobaSettleAnswer {
        // 1. 加载离线玩家主档
        val storedPlayer = Db.dbPlayer.findOne(req.playerId)
        if (storedPlayer == null) {
            logger.warn { "离线英雄峡谷结算找不到玩家文档: playerId=${req.playerId}" }
            return GameMobaSettleAnswer.newBuilder().setOk(false).build()
        }
        // 2. 计算结算结果并按资格叠加离线任务进度后落库
        val (baseSettled, beansDelta, scoreDelta) = computeSettledProfile(storedPlayer, req)
        val settledPlayer = if (isTaskEligible(req) && !req.refundEntryFee) {
            taskService.recordOfflineMobaSettlement(baseSettled, req)
        } else {
            baseSettled
        }
        Db.dbPlayer.replace(settledPlayer)
        // 3. 按需刷新双榜并同步 Center 离线摘要，返回结算结果
        if (beansDelta != 0L || scoreDelta != 0) {
            rankService.syncPlayerRank(settledPlayer)
        }
        Cluster.postCenter { stub ->
            stub.updatePlayerBrief(
                CenterUpdateBriefAsk.newBuilder()
                    .setBrief(settledPlayer.toBrief(online = false))
                    .build(),
            )
        }
        return GameMobaSettleAnswer.newBuilder()
            .setOk(true)
            .setBeansDelta(beansDelta)
            .setScoreDelta(scoreDelta)
            .setNewBeans(settledPlayer.beans)
            .setNewScore(settledPlayer.score)
            .build()
    }

    /*
     功能：按三模式经济规则计算豆子变动、竞技积分变动与战绩累计（纯函数便于单测）。
     */
    fun computeSettledProfile(
        playerBefore: DbPlayer,
        req: GameMobaSettleAsk,
    ): Triple<DbPlayer, Long, Int> {
        // 1. 停服异常中止时直接全额退还 5v5 真人匹配预扣入场豆
        if (req.refundEntryFee) {
            val pvpCfg = MobaConfigModule.getModeConfig(MobaConfigModule.MODE_PVP_MATCH)
            val refundBeans = pvpCfg?.entryFeeBeans?.coerceAtLeast(0L) ?: 50L
            val refundedPlayer = playerBefore.withBeans(playerBefore.beans + refundBeans)
            return Triple(refundedPlayer, refundBeans, 0)
        }

        // 2. 按人机/约战/5v5 真人三种模式分别计算欢乐豆与积分变动
        val todayKey = GameClock.currentDayKey()
        val oldStats = playerBefore.mobaStats
        var beansDelta = 0L
        var scoreDelta = 0
        var newLastBotRewardDay = oldStats.lastBotRewardDay
        var newBotRewardCountToday = oldStats.botRewardCountToday

        when (req.modeType) {
            MobaModeType.MobaModeBot -> {
                val botCfg = MobaConfigModule.getModeConfig(MobaConfigModule.MODE_BOT)
                if (req.won && botCfg != null && botCfg.winRewardBeans > 0L) {
                    val usedToday = if (oldStats.lastBotRewardDay == todayKey) oldStats.botRewardCountToday else 0
                    val limit = botCfg.dailyRewardLimit
                    if (limit == 0 || usedToday < limit) {
                        beansDelta = botCfg.winRewardBeans
                        newLastBotRewardDay = todayKey
                        newBotRewardCountToday = usedToday + 1
                    }
                }
            }
            MobaModeType.MobaModeCustom -> {
                // 好友约战免费且不刷豆子与积分榜
                beansDelta = 0L
                scoreDelta = 0
            }
            MobaModeType.MobaModePvpMatch -> {
                val pvpCfg = MobaConfigModule.getModeConfig(MobaConfigModule.MODE_PVP_MATCH)
                if (pvpCfg != null) {
                    if (req.won) {
                        beansDelta = pvpCfg.winRewardBeans
                        scoreDelta = pvpCfg.scoreWinDelta + if (req.isMvp) pvpCfg.mvpBonusScore else 0
                    } else {
                        beansDelta = 0L
                        scoreDelta = pvpCfg.scoreLoseDelta
                    }
                }
            }
            else -> {
                // 未知模式不变动资产
            }
        }

        // 3. 汇总新资产、积分与英雄峡谷累计战绩，构造更新后的档案
        val newBeans = (playerBefore.beans + beansDelta).coerceAtLeast(0L)
        val newScore = (playerBefore.score + scoreDelta).coerceAtLeast(0)
        val updatedStats = updateStats(oldStats, req, newLastBotRewardDay, newBotRewardCountToday)
        val updatedProfile = playerBefore.withBeans(newBeans).copy(
            score = newScore,
            mobaStats = updatedStats,
        )
        return Triple(updatedProfile, beansDelta, scoreDelta)
    }

    /*
     功能：校验该局是否满足任务计数条件（快速人机主动认输不足 mobaTaskMinDurationSec 不计入防刷）。
     */
    fun isTaskEligible(req: GameMobaSettleAsk): Boolean {
        if (req.replayId <= 0L || req.endedAtMillis <= 0L) {
            return false
        }
        if (req.modeType == MobaModeType.MobaModeBot && req.endReason == MobaEndReason.MobaEndSurrender) {
            return req.durationSec >= MobaConfigModule.taskMinDurationSec
        }
        return true
    }

    private fun updateStats(
        oldStats: MobaPlayerStats,
        req: GameMobaSettleAsk,
        lastBotRewardDay: String,
        botRewardCountToday: Int,
    ): MobaPlayerStats {
        // 1. 按模式累加胜负场次、KDA、MVP、推塔数与人机领奖日计数
        return oldStats.copy(
            pvpWins = if (req.modeType == MobaModeType.MobaModePvpMatch && req.won) oldStats.pvpWins + 1 else oldStats.pvpWins,
            pvpLosses = if (req.modeType == MobaModeType.MobaModePvpMatch && !req.won) oldStats.pvpLosses + 1 else oldStats.pvpLosses,
            botWins = if (req.modeType == MobaModeType.MobaModeBot && req.won) oldStats.botWins + 1 else oldStats.botWins,
            botLosses = if (req.modeType == MobaModeType.MobaModeBot && !req.won) oldStats.botLosses + 1 else oldStats.botLosses,
            customGames = if (req.modeType == MobaModeType.MobaModeCustom) oldStats.customGames + 1 else oldStats.customGames,
            totalKills = oldStats.totalKills + req.kills.coerceAtLeast(0),
            totalDeaths = oldStats.totalDeaths + req.deaths.coerceAtLeast(0),
            totalAssists = oldStats.totalAssists + req.assists.coerceAtLeast(0),
            mvpCount = if (req.isMvp) oldStats.mvpCount + 1 else oldStats.mvpCount,
            towersDestroyed = oldStats.towersDestroyed + req.towersDestroyed.coerceAtLeast(0),
            maxKillsInGame = maxOf(oldStats.maxKillsInGame, req.kills.coerceAtLeast(0)),
            lastBotRewardDay = lastBotRewardDay,
            botRewardCountToday = botRewardCountToday,
        )
    }
}
