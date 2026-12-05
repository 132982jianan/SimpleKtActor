package game.game.modules.player.manager

import game.common.mongo.Db
import game.common.rpc.Cluster
import game.game.modules.task.TaskService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.rank.RankService
import game.rpc.proto.CenterUpdateBriefAsk
import game.rpc.proto.GameGuildChangedAsk
import game.rpc.proto.GameSettleAnswer
import game.rpc.proto.GameSettleAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：离线玩家数据兜底管理器，负责离线对局结算落库与离线公会归属更新。
 */
object PlayerOfflineManager : IService {
    private val taskService: TaskService
        get() = SingletonFactory.getInst(TaskService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    // 玩家排行榜同步管理器
    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    /*
     功能：当对局结束时玩家已离线，直接落库更新豆子/积分/战绩并刷新排行榜。
     */
    suspend fun settleOffline(request: GameSettleAsk): GameSettleAnswer {
        val storedPlayer = Db.dbPlayer.findOne(request.playerId)
        if (storedPlayer == null) {
            logger.warn { "离线对局结算找不到玩家文档: playerId=${request.playerId}" }
            return GameSettleAnswer.newBuilder().setOk(false).build()
        }

        val newBeans = (storedPlayer.beans + request.beansDelta).coerceAtLeast(0L)
        val newScore = (storedPlayer.score + request.scoreDelta).coerceAtLeast(0)
        val settledBasePlayer = storedPlayer.copy(
            beans = newBeans,
            score = newScore,
            wins = if (request.outcome == 1) {
                storedPlayer.wins + 1
            } else {
                storedPlayer.wins
            },
            losses = if (request.outcome == 2) {
                storedPlayer.losses + 1
            } else {
                storedPlayer.losses
            },
            draws = if (request.outcome == 3) {
                storedPlayer.draws + 1
            } else {
                storedPlayer.draws
            },
        )
        val settledPlayer = taskService.recordOfflineSettlement(settledBasePlayer, request)
        Db.dbPlayer.replace(settledPlayer)
        rankService.syncPlayerRank(settledPlayer)

        Cluster.postCenter { stub ->
            stub.updatePlayerBrief(
                CenterUpdateBriefAsk.newBuilder()
                    .setBrief(settledPlayer.toBrief(online = false))
                    .build(),
            )
        }
        return GameSettleAnswer.newBuilder()
            .setOk(true)
            .setNewBeans(newBeans)
            .setNewScore(newScore)
            .build()
    }

    /*
     功能：离线玩家公会归属变更落库同步。
     */
    suspend fun updateOfflineGuild(request: GameGuildChangedAsk) {
        val offlinePlayer = Db.dbPlayer.findOne(request.playerId) ?: return
        Db.dbPlayer.replace(
            offlinePlayer.copy(
                guildId = request.guildId,
                guildName = request.guildName,
            ),
        )
    }
}
