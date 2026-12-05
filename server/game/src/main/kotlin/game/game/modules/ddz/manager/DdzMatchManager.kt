package game.game.modules.ddz.manager

import game.common.actor.Actor
import game.common.context.NodeContext
import game.common.modules.ddz.config.DdzConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.model.PlayerActorId
import game.proto.DdzMatchCancelResp
import game.proto.DdzMatchStartReq
import game.proto.DdzMatchStartResp
import game.proto.DdzMatchSuccessPush
import game.proto.DdzTierInfo
import game.proto.DdzTierListResp
import game.proto.ErrorCode
import game.proto.GameType
import game.rpc.proto.CenterCancelDdzMatchAsk
import game.rpc.proto.CenterDdzQueueStatsAsk
import game.rpc.proto.CenterJoinDdzMatchAsk
import game.rpc.proto.GameDdzMatchSuccessAsk

/*
 功能：Game 斗地主场次列表组装、入场豆门槛校验、匹配入队/取消与匹配成功房间绑定管理器。
 */
object DdzMatchManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：拉取 Luban 场次配置并聚合 Center 当前排队人数，返回给客户端。
     */
    suspend fun handleDdzTierList(player: Player) {
        val queueStatsAnswer = Cluster.callCenter { stub ->
            stub.ddzQueueStats(CenterDdzQueueStatsAsk.getDefaultInstance())
        }
        val tierId2QueueSizeMap = queueStatsAnswer?.tierId2QueueSizeMapMap ?: emptyMap()

        val respBuilder = DdzTierListResp.newBuilder().setCode(ErrorCode.ErrOk)
        for (tierConfig in DdzConfigModule.enabledTierList) {
            respBuilder.addTiers(
                DdzTierInfo.newBuilder()
                    .setTierId(tierConfig.tierId)
                    .setName(tierConfig.name)
                    .setBaseScore(tierConfig.baseScore)
                    .setMinBeans(tierConfig.minBeans)
                    .setMaxBeans(tierConfig.maxBeans)
                    .setMaxMultiplier(tierConfig.maxMultiplier)
                    .setScoreWinDelta(tierConfig.scoreWinDelta)
                    .setScoreLoseDelta(tierConfig.scoreLoseDelta)
                    .setQueueSize(tierId2QueueSizeMap[tierConfig.tierId] ?: 0)
                    .build(),
            )
        }
        playerService.postToClient(player, respBuilder.build())
    }

    /*
     功能：在 PlayerActor 邮箱内校验跨玩法互斥与场次豆子门槛（不预扣豆），并请求 Center 加入 3 人队列。
     */
    suspend fun handleDdzMatchStart(player: Player, request: DdzMatchStartReq) {
        val tierId = request.tierId
        if (player.roomId != null) {
            playerService.postToClient(
                player,
                DdzMatchStartResp.newBuilder()
                    .setCode(ErrorCode.MatchAlreadyInRoom)
                    .setTierId(tierId)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (player.matchingGameType != GameType.GameUnknown) {
            playerService.postToClient(
                player,
                DdzMatchStartResp.newBuilder()
                    .setCode(ErrorCode.MatchAlreadyInQueue)
                    .setTierId(tierId)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        val tierConfig = DdzConfigModule.getEnabledTier(tierId)
        if (tierConfig == null) {
            playerService.postToClient(
                player,
                DdzMatchStartResp.newBuilder()
                    .setCode(ErrorCode.DdzTierNotFound)
                    .setTierId(tierId)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }
        val currentBeans = player.dbPlayer.beans
        if (currentBeans < tierConfig.minBeans) {
            playerService.postToClient(
                player,
                DdzMatchStartResp.newBuilder()
                    .setCode(ErrorCode.BeanNotEnough)
                    .setTierId(tierId)
                    .setRemainBeans(currentBeans)
                    .build(),
            )
            return
        }
        if (tierConfig.maxBeans > 0L && currentBeans > tierConfig.maxBeans) {
            playerService.postToClient(
                player,
                DdzMatchStartResp.newBuilder()
                    .setCode(ErrorCode.DdzBeansOverTierLimit)
                    .setTierId(tierId)
                    .setRemainBeans(currentBeans)
                    .build(),
            )
            return
        }

        val joinAnswer = Cluster.callCenter { stub ->
            stub.joinDdzMatch(
                CenterJoinDdzMatchAsk.newBuilder()
                    .setBrief(player.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setTierId(tierId)
                    .build(),
            )
        }
        if (joinAnswer == null || joinAnswer.code != ErrorCode.ErrOk) {
            playerService.postToClient(
                player,
                DdzMatchStartResp.newBuilder()
                    .setCode(joinAnswer?.code ?: ErrorCode.ErrServerBusy)
                    .setTierId(tierId)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        if (player.roomId == null) {
            player.matchingGameType = GameType.GameDdz
            player.matchingTierId = tierId
        }
        playerService.postToClient(
            player,
            DdzMatchStartResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setTierId(tierId)
                .setQueueSize(joinAnswer.queueSize)
                .setRemainBeans(player.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：请求 Center 移出斗地主匹配队列并清理本地排队态。
     */
    suspend fun handleDdzMatchCancel(player: Player) {
        val cancelAnswer = Cluster.callCenter { stub ->
            stub.cancelDdzMatch(
                CenterCancelDdzMatchAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        if (cancelAnswer == null) {
            playerService.postToClient(
                player,
                DdzMatchCancelResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
            )
            return
        }
        if (cancelAnswer.removed && player.matchingGameType == GameType.GameDdz) {
            player.matchingGameType = GameType.GameUnknown
            player.matchingTierId = 0
        }
        playerService.postToClient(
            player,
            DdzMatchCancelResp.newBuilder().setCode(cancelAnswer.code).build(),
        )
    }

    /*
     功能：匹配成功时在 PlayerActor 邮箱内绑定斗地主房间并下发 DdzMatchSuccessPush。
     */
    fun applyDdzMatchAssignment(
        actor: Actor<PlayerActorId, Player>,
        req: GameDdzMatchSuccessAsk,
    ) {
        if (!actor.hasState()) {
            return
        }
        val state = actor.state
        state.matchingGameType = GameType.GameUnknown
        state.matchingTierId = 0
        state.activeGameType = GameType.GameDdz
        state.roomId = req.roomId
        state.roomNodeId = NodeId(req.roomNodeId)

        playerService.postToClient(
            state,
            DdzMatchSuccessPush.newBuilder()
                .setRoomId(req.roomId)
                .setTierId(req.tierId)
                .setTierName(req.tierName)
                .setMySeat(req.mySeat)
                .build(),
        )
    }
}
