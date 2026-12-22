package game.game.modules.gomoku.manager

import game.common.actor.Actor
import game.common.modules.event.EventService
import game.common.mongo.Db
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.actor.PlayerActor
import game.game.modules.rank.RankService
import game.game.modules.task.TaskService
import game.proto.GameType
import game.rpc.proto.CenterUpdateBriefAsk
import game.rpc.proto.GameGomokuSettleAnswer
import game.rpc.proto.GameGomokuSettleAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：Game 侧五子棋终局结算与主档战绩同步管理器（在线与离线统一入口）。
 */
object GomokuSettleManager : IService {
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
     功能：将五子棋对局结算计入玩家主档，同步余额、积分和战绩。
     */
    suspend fun applyGomokuSettlement(
        actor: PlayerActor,
        req: GameGomokuSettleAsk,
    ): GameGomokuSettleAnswer {
        // 1. 校验玩家 Actor 在线态，清理五子棋房间绑定与匹配队列标记
        if (!actor.hasState()) {
            return GameGomokuSettleAnswer.newBuilder().setOk(false).build()
        }
        val state = actor.state.player
        if (state.roomId == req.roomId && state.activeGameType == GameType.GameGomoku) {
            state.roomId = null
            state.roomNodeId = null
            state.activeGameType = GameType.GameUnknown
        }
        if (state.matchingGameType == GameType.GameGomoku) {
            state.matchingGameType = GameType.GameUnknown
            state.matchingTierId = 0
        }

        // 2. 更新豆子余额、积分与五子棋胜负平战绩，并派发对局结算任务事件
        val playerBeforeSettlement = state.dbPlayer
        val newBeans = (playerBeforeSettlement.beans + req.beansDelta).coerceAtLeast(0L)
        val newScore = (playerBeforeSettlement.score + req.scoreDelta).coerceAtLeast(0)
        val oldStats = playerBeforeSettlement.gomokuStats
        val settledPlayer = playerBeforeSettlement.withBeans(newBeans).copy(
            score = newScore,
            gomokuStats = oldStats.copy(
                wins = if (req.outcome == 1) oldStats.wins + 1 else oldStats.wins,
                losses = if (req.outcome == 2) oldStats.losses + 1 else oldStats.losses,
                draws = if (req.outcome == 3) oldStats.draws + 1 else oldStats.draws,
            ),
        )
        state.dbPlayer = settledPlayer
        eventService.sendEventData(
            PlayerGameSettledEventData.fromGomoku(
                player = state,
                settlement = req,
                nowMillis = GameClock.nowMillis(),
            ),
        )

        // 3. 同步排行榜、Center 玩家摘要及客户端资料并返回最新余额与积分
        val latestPlayer = state.dbPlayer
        rankService.syncPlayerRank(latestPlayer)
        playerService.postCenterUpdatePlayerBrief(latestPlayer, online = true)
        playerService.postPlayerInfoSync(state)

        return GameGomokuSettleAnswer.newBuilder()
            .setOk(true)
            .setNewBeans(newBeans)
            .setNewScore(newScore)
            .build()
    }

    /*
     功能：当五子棋对局结束时玩家已离线，直接落库更新豆子、积分、五子棋战绩并推进离线任务与排行榜。
     */
    suspend fun applyOfflineGomokuSettlement(request: GameGomokuSettleAsk): GameGomokuSettleAnswer {
        // 1. 从 MongoDB 加载离线玩家档案
        val storedPlayer = Db.dbPlayer.findOne(request.playerId)
        if (storedPlayer == null) {
            logger.warn { "离线五子棋对局结算找不到玩家文档: playerId=${request.playerId}" }
            return GameGomokuSettleAnswer.newBuilder().setOk(false).build()
        }

        // 2. 更新豆子、积分、五子棋战绩与离线任务进度并持久化至数据库
        val newBeans = (storedPlayer.beans + request.beansDelta).coerceAtLeast(0L)
        val newScore = (storedPlayer.score + request.scoreDelta).coerceAtLeast(0)
        val oldStats = storedPlayer.gomokuStats
        val settledBasePlayer = storedPlayer.withBeans(newBeans).copy(
            score = newScore,
            gomokuStats = oldStats.copy(
                wins = if (request.outcome == 1) oldStats.wins + 1 else oldStats.wins,
                losses = if (request.outcome == 2) oldStats.losses + 1 else oldStats.losses,
                draws = if (request.outcome == 3) oldStats.draws + 1 else oldStats.draws,
            ),
        )
        val settledPlayer = taskService.recordOfflineGomokuSettlement(settledBasePlayer, request)
        Db.dbPlayer.replace(settledPlayer)
        // 3. 刷新排行榜与 Center 离线玩家摘要后返回结算结果
        rankService.syncPlayerRank(settledPlayer)

        Cluster.postCenter { stub ->
            stub.updatePlayerBrief(
                CenterUpdateBriefAsk.newBuilder()
                    .setBrief(settledPlayer.toBrief(online = false))
                    .build(),
            )
        }
        return GameGomokuSettleAnswer.newBuilder()
            .setOk(true)
            .setNewBeans(newBeans)
            .setNewScore(newScore)
            .build()
    }
}
