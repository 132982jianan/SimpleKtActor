package game.game.modules.mj.manager

import game.common.actor.Actor
import game.common.context.NodeContext
import game.common.modules.mj.config.MjConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.actor.PlayerActor
import game.proto.ErrorCode
import game.proto.GameType
import game.proto.MjMatchCancelResp
import game.proto.MjMatchStartReq
import game.proto.MjMatchStartResp
import game.proto.MjMatchSuccessPush
import game.proto.MjTierInfo
import game.proto.MjTierListResp
import game.rpc.proto.CenterCancelMjMatchAsk
import game.rpc.proto.CenterJoinMjMatchAsk
import game.rpc.proto.CenterMjQueueStatsAsk
import game.rpc.proto.GameMjMatchSuccessAsk

/*
 功能：Game 经典麻将场次列表组装、入场豆门槛校验、匹配入队/取消与匹配成功房间绑定管理器。
 */
object MjMatchManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：拉取 Luban 麻将场次配置并聚合 Center 当前排队人数，返回给客户端。
     */
    suspend fun handleMjTierList(player: Player) {
        // 1. 向 Center 拉取各麻将场次当前排队人数
        val queueStatsAnswer = Cluster.callCenter { stub ->
            stub.mjQueueStats(CenterMjQueueStatsAsk.getDefaultInstance())
        }
        val tierIdToQueueSizeMap = queueStatsAnswer?.tierId2QueueSizeMapMap ?: emptyMap()

        // 2. 遍历启用的场次配置并组装场次列表响应
        val responseBuilder = MjTierListResp.newBuilder().setCode(ErrorCode.ErrOk)
        for (tierConfig in MjConfigModule.enabledTierList) {
            responseBuilder.addTiers(
                MjTierInfo.newBuilder()
                    .setTierId(tierConfig.tierId)
                    .setName(tierConfig.name)
                    .setBaseScore(tierConfig.baseScore)
                    .setMinBeans(tierConfig.minBeans)
                    .setMaxBeans(tierConfig.maxBeans)
                    .setMaxMultiplier(tierConfig.maxMultiplier)
                    .setScoreWinDelta(tierConfig.scoreWinDelta)
                    .setScoreLoseDelta(tierConfig.scoreLoseDelta)
                    .setQueueSize(tierIdToQueueSizeMap[tierConfig.tierId] ?: 0)
                    .build(),
            )
        }
        // 3. 推送场次列表给客户端
        playerService.postToClient(player, responseBuilder.build())
    }

    /*
     功能：在 PlayerActor 邮箱内校验跨玩法互斥与场次豆子门槛（不预扣豆），并请求 Center 加入 4 人队列。
     */
    suspend fun handleMjMatchStart(player: Player, mjMatchStartReq: MjMatchStartReq) {
        // 1. 校验玩家当前未处于房间内或跨玩法匹配队列中
        val tierId = mjMatchStartReq.tierId
        if (player.roomId != null) {
            playerService.postToClient(
                player,
                MjMatchStartResp.newBuilder()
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
                MjMatchStartResp.newBuilder()
                    .setCode(ErrorCode.MatchAlreadyInQueue)
                    .setTierId(tierId)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 2. 校验麻将场次配置及玩家欢乐豆上下限门槛
        val tierConfig = MjConfigModule.getEnabledTier(tierId)
        if (tierConfig == null) {
            playerService.postToClient(
                player,
                MjMatchStartResp.newBuilder()
                    .setCode(ErrorCode.MjTierNotFound)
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
                MjMatchStartResp.newBuilder()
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
                MjMatchStartResp.newBuilder()
                    .setCode(ErrorCode.MjBeansOverTierLimit)
                    .setTierId(tierId)
                    .setRemainBeans(currentBeans)
                    .build(),
            )
            return
        }

        // 3. 请求 Center 加入对应场次的 4 人匹配队列
        val joinAnswer = Cluster.callCenter { stub ->
            stub.joinMjMatch(
                CenterJoinMjMatchAsk.newBuilder()
                    .setBrief(player.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setTierId(tierId)
                    .build(),
            )
        }
        if (joinAnswer == null || joinAnswer.code != ErrorCode.ErrOk) {
            playerService.postToClient(
                player,
                MjMatchStartResp.newBuilder()
                    .setCode(joinAnswer?.code ?: ErrorCode.ErrServerBusy)
                    .setTierId(tierId)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 4. 更新本地排队状态并回发匹配入队成功响应
        if (player.roomId == null) {
            player.matchingGameType = GameType.GameMahjong
            player.matchingTierId = tierId
        }
        playerService.postToClient(
            player,
            MjMatchStartResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setTierId(tierId)
                .setQueueSize(joinAnswer.queueSize)
                .setRemainBeans(player.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：请求 Center 移出麻将匹配队列并清理本地排队态。
     */
    suspend fun handleMjMatchCancel(player: Player) {
        // 1. 请求 Center 将玩家移出麻将匹配队列
        val cancelAnswer = Cluster.callCenter { stub ->
            stub.cancelMjMatch(
                CenterCancelMjMatchAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        if (cancelAnswer == null) {
            playerService.postToClient(
                player,
                MjMatchCancelResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
            )
            return
        }
        // 2. 若移出成功则清理本地麻将排队状态
        if (cancelAnswer.removed && player.matchingGameType == GameType.GameMahjong) {
            player.matchingGameType = GameType.GameUnknown
            player.matchingTierId = 0
        }
        // 3. 回发取消匹配结果给客户端
        playerService.postToClient(
            player,
            MjMatchCancelResp.newBuilder().setCode(cancelAnswer.code).build(),
        )
    }

    /*
     功能：匹配成功时在 PlayerActor 邮箱内绑定麻将房间并下发 MjMatchSuccessPush。
     */
    fun applyMjMatchAssignment(
        playerActor: PlayerActor,
        gameMjMatchSuccessAsk: GameMjMatchSuccessAsk,
    ) {
        // 1. 校验 Actor 状态有效并重置排队态、绑定麻将房间信息
        if (!playerActor.hasState()) {
            return
        }
        val player = playerActor.state.player
        player.matchingGameType = GameType.GameUnknown
        player.matchingTierId = 0
        player.activeGameType = GameType.GameMahjong
        player.roomId = gameMjMatchSuccessAsk.roomId
        player.roomNodeId = NodeId(gameMjMatchSuccessAsk.roomNodeId)

        // 2. 下发匹配成功推送通知客户端进入牌局
        playerService.postToClient(
            player,
            MjMatchSuccessPush.newBuilder()
                .setRoomId(gameMjMatchSuccessAsk.roomId)
                .setTierId(gameMjMatchSuccessAsk.tierId)
                .setTierName(gameMjMatchSuccessAsk.tierName)
                .setMySeat(gameMjMatchSuccessAsk.mySeat)
                .build(),
        )
    }
}
