package game.game.modules.ddz.manager

import game.common.context.NodeContext
import game.common.modules.ddz.config.DdzConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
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
    suspend fun handleDdzTierList(playerActor: PlayerActor) {
        // 1. 向 Center 查询各斗地主场次的实时排队人数
        val playerActorState = playerActor.state
        val centerDdzQueueStatsAnswer = Cluster.callCenter { stub ->
            stub.ddzQueueStats(CenterDdzQueueStatsAsk.getDefaultInstance())
        }
        val tierId2QueueSizeMap = centerDdzQueueStatsAnswer?.tierId2QueueSizeMapMap ?: emptyMap()

        // 2. 结合配置表组装已开放场次列表与排队人数并下发客户端
        val ddzTierListRespBuilder = DdzTierListResp.newBuilder().setCode(ErrorCode.ErrOk)
        for (tierConfig in DdzConfigModule.enabledTierList) {
            ddzTierListRespBuilder.addTiers(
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
        playerService.postToClient(playerActorState, ddzTierListRespBuilder.build())
    }

    /*
     功能：在 PlayerActor 邮箱内校验跨玩法互斥与场次豆子门槛（不预扣豆），并请求 Center 加入 3 人队列。
     */
    suspend fun handleDdzMatchStart(playerActor: PlayerActor, ddzMatchStartReq: DdzMatchStartReq) {
        // 1. 校验玩家当前不处于房间或匹配队列中，且目标场次存在并满足豆子门槛
        val playerActorState = playerActor.state
        val tierId = ddzMatchStartReq.tierId
        if (playerActorState.roomId != null) {
            playerService.postToClient(
                playerActorState,
                DdzMatchStartResp.newBuilder()
                    .setCode(ErrorCode.MatchAlreadyInRoom)
                    .setTierId(tierId)
                    .setRemainBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (playerActorState.matchingGameType != GameType.GameUnknown) {
            playerService.postToClient(
                playerActorState,
                DdzMatchStartResp.newBuilder()
                    .setCode(ErrorCode.MatchAlreadyInQueue)
                    .setTierId(tierId)
                    .setRemainBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        val tierConfig = DdzConfigModule.getEnabledTier(tierId)
        if (tierConfig == null) {
            playerService.postToClient(
                playerActorState,
                DdzMatchStartResp.newBuilder()
                    .setCode(ErrorCode.DdzTierNotFound)
                    .setTierId(tierId)
                    .setRemainBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }
        val currentBeans = playerActorState.dbPlayer.beans
        if (currentBeans < tierConfig.minBeans) {
            playerService.postToClient(
                playerActorState,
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
                playerActorState,
                DdzMatchStartResp.newBuilder()
                    .setCode(ErrorCode.DdzBeansOverTierLimit)
                    .setTierId(tierId)
                    .setRemainBeans(currentBeans)
                    .build(),
            )
            return
        }

        // 2. 请求 Center 将玩家加入对应场次的 3 人斗地主匹配队列
        val centerJoinDdzMatchAnswer = Cluster.callCenter { stub ->
            stub.joinDdzMatch(
                CenterJoinDdzMatchAsk.newBuilder()
                    .setBrief(playerActorState.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setTierId(tierId)
                    .build(),
            )
        }
        if (centerJoinDdzMatchAnswer == null || centerJoinDdzMatchAnswer.code != ErrorCode.ErrOk) {
            playerService.postToClient(
                playerActorState,
                DdzMatchStartResp.newBuilder()
                    .setCode(centerJoinDdzMatchAnswer?.code ?: ErrorCode.ErrServerBusy)
                    .setTierId(tierId)
                    .setRemainBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 3. 入队成功后更新本地匹配态并向客户端下发队列响应
        if (playerActorState.roomId == null) {
            playerActorState.matchingGameType = GameType.GameDdz
            playerActorState.matchingTierId = tierId
        }
        playerService.postToClient(
            playerActorState,
            DdzMatchStartResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setTierId(tierId)
                .setQueueSize(centerJoinDdzMatchAnswer.queueSize)
                .setRemainBeans(playerActorState.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：请求 Center 移出斗地主匹配队列并清理本地排队态。
     */
    suspend fun handleDdzMatchCancel(playerActor: PlayerActor) {
        // 1. 向 Center 请求将玩家移出斗地主匹配队列
        val playerActorState = playerActor.state
        val centerCancelDdzMatchAnswer = Cluster.callCenter { stub ->
            stub.cancelDdzMatch(
                CenterCancelDdzMatchAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
        if (centerCancelDdzMatchAnswer == null) {
            playerService.postToClient(
                playerActorState,
                DdzMatchCancelResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
            )
            return
        }
        // 2. 确认移出后清理本地匹配状态并返回取消结果
        if (centerCancelDdzMatchAnswer.removed && playerActorState.matchingGameType == GameType.GameDdz) {
            playerActorState.matchingGameType = GameType.GameUnknown
            playerActorState.matchingTierId = 0
        }
        playerService.postToClient(
            playerActorState,
            DdzMatchCancelResp.newBuilder().setCode(centerCancelDdzMatchAnswer.code).build(),
        )
    }

    /*
     功能：匹配成功时在 PlayerActor 邮箱内绑定斗地主房间并下发 DdzMatchSuccessPush。
     */
    fun applyDdzMatchAssignment(
        playerActor: PlayerActor,
        gameDdzMatchSuccessAsk: GameDdzMatchSuccessAsk,
    ) {
        // 1. 校验玩家 Actor 在线态，清理匹配态并绑定斗地主房间与 Room 节点
        if (!playerActor.hasState()) {
            return
        }
        val playerActorState = playerActor.state
        playerActorState.matchingGameType = GameType.GameUnknown
        playerActorState.matchingTierId = 0
        playerActorState.activeGameType = GameType.GameDdz
        playerActorState.roomId = gameDdzMatchSuccessAsk.roomId
        playerActorState.roomNodeId = NodeId(gameDdzMatchSuccessAsk.roomNodeId)

        // 2. 向客户端推送斗地主匹配成功通知
        playerService.postToClient(
            playerActorState,
            DdzMatchSuccessPush.newBuilder()
                .setRoomId(gameDdzMatchSuccessAsk.roomId)
                .setTierId(gameDdzMatchSuccessAsk.tierId)
                .setTierName(gameDdzMatchSuccessAsk.tierName)
                .setMySeat(gameDdzMatchSuccessAsk.mySeat)
                .build(),
        )
    }
}
