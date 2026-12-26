package game.game.modules.moba.manager

import game.common.context.NodeContext
import game.common.modules.moba.config.MobaConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.rank.RankService
import game.proto.ErrorCode
import game.proto.GameType
import game.proto.MobaMatchCancelResp
import game.proto.MobaMatchStartResp
import game.proto.MobaMatchSuccessPush
import game.proto.MobaModeInfoResp
import game.proto.MobaStartBotReq
import game.proto.MobaStartBotResp
import game.rpc.proto.CenterMobaMatchCancelAsk
import game.rpc.proto.CenterMobaMatchStartAsk
import game.rpc.proto.CenterMobaModeStatsAsk
import game.rpc.proto.CenterMobaStartBotAsk
import game.rpc.proto.GameMobaMatchSuccessAsk

/*
 功能：英雄峡谷模式信息查询、快速人机秒开、5v5 真人公共匹配（无锁预扣与取消全额退豆）及开局房间绑定管理器。
 */
object MobaMatchProxyManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val mobaProtoManager: MobaProtoManager
        get() = SingletonFactory.getInst(MobaProtoManager::class.java)

    /*
     功能：查询 3 种英雄峡谷模式配置、今日人机奖豆余次与 5v5 真人当前排队人数。
     */
    suspend fun handleModeInfo(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val centerMobaModeStatsAnswer = Cluster.callCenter { stub ->
            stub.mobaModeStats(CenterMobaModeStatsAsk.getDefaultInstance())
        }
        val mobaModeInfoResp = MobaModeInfoResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .addAllModes(mobaProtoManager.buildModeItems())
            .setBotRewardRemaining(mobaProtoManager.computeBotRewardRemaining(playerActorState.dbPlayer.mobaStats))
            .setPvpQueueSize(centerMobaModeStatsAnswer?.pvpQueueSize ?: 0)
            .build()
        playerService.postToClient(playerActorState, mobaModeInfoResp)
    }

    /*
     功能：校验五玩法互斥后，通过 Center 开启快速人机 1v9 对局并绑定 Room。
     */
    suspend fun handleStartBot(playerActor: PlayerActor, mobaStartBotReq: MobaStartBotReq) {
        // 1. 校验玩家当前未处于任何匹配队列或房间中
        val playerActorState = playerActor.state
        if (playerActorState.isInAnyMatchQueue) {
            playerService.postToClient(playerActorState, MobaStartBotResp.newBuilder().setCode(ErrorCode.MatchAlreadyInQueue).build())
            return
        }
        if (playerActorState.roomId != null) {
            playerService.postToClient(playerActorState, MobaStartBotResp.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build())
            return
        }

        // 2. 请求 Center 开启快速人机对局并分配 MOBA 房间
        val centerMobaStartBotAnswer = Cluster.callCenter { stub ->
            stub.mobaStartBotGame(
                CenterMobaStartBotAsk.newBuilder()
                    .setBrief(playerActorState.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setAiDifficulty(mobaStartBotReq.aiDifficulty)
                    .build(),
            )
        }
        if (centerMobaStartBotAnswer == null) {
            playerService.postToClient(playerActorState, MobaStartBotResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
            return
        }
        // 3. 绑定本地对局房间信息并回传开局响应
        if (centerMobaStartBotAnswer.code == ErrorCode.ErrOk && centerMobaStartBotAnswer.roomId > 0L && centerMobaStartBotAnswer.roomNodeId > 0) {
            playerActorState.activeGameType = GameType.GameMoba
            playerActorState.roomId = centerMobaStartBotAnswer.roomId
            playerActorState.roomNodeId = NodeId(centerMobaStartBotAnswer.roomNodeId)
        }
        playerService.postToClient(
            playerActorState,
            MobaStartBotResp.newBuilder()
                .setCode(centerMobaStartBotAnswer.code)
                .setRoomId(centerMobaStartBotAnswer.roomId)
                .build(),
        )
    }

    /*
     功能：校验五玩法互斥并在 PlayerActor 串行预扣 50 豆后加入 5v5 真人匹配队列，远端失败立即回滚。
     */
    suspend fun handleMatchStart(playerActor: PlayerActor) {
        // 1. 校验玩家空闲态、5v5 模式开关及入场豆余额
        val playerActorState = playerActor.state
        if (playerActorState.isInAnyMatchQueue) {
            playerService.postToClient(playerActorState, MobaMatchStartResp.newBuilder().setCode(ErrorCode.MatchAlreadyInQueue).build())
            return
        }
        if (playerActorState.roomId != null) {
            playerService.postToClient(playerActorState, MobaMatchStartResp.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build())
            return
        }

        val pvpConfig = MobaConfigModule.getModeConfig(MobaConfigModule.MODE_PVP_MATCH)
        if (pvpConfig == null || !pvpConfig.enabled) {
            playerService.postToClient(playerActorState, MobaMatchStartResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
            return
        }

        val entryFee = pvpConfig.entryFeeBeans.coerceAtLeast(0L)
        if (playerActorState.dbPlayer.beans < entryFee) {
            playerService.postToClient(playerActorState, MobaMatchStartResp.newBuilder().setCode(ErrorCode.BeanNotEnough).build())
            return
        }

        // 2. 在 PlayerActor 邮箱内串行预扣入场豆并标记匹配态
        if (entryFee > 0L) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans - entryFee)
        }
        playerActorState.matchingGameType = GameType.GameMoba

        // 3. 请求 Center 加入 5v5 真人匹配队列，失败时立即全额回滚入场豆
        val centerMobaMatchStartAnswer = Cluster.callCenter { stub ->
            stub.mobaMatchStart(
                CenterMobaMatchStartAsk.newBuilder()
                    .setBrief(playerActorState.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setEntryFeeBeans(entryFee)
                    .build(),
            )
        }
        if (centerMobaMatchStartAnswer == null || centerMobaMatchStartAnswer.code != ErrorCode.ErrOk) {
            // 远端校验失败或网络异常，立即全额回滚入场豆
            if (entryFee > 0L) {
                playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + entryFee)
            }
            playerActorState.matchingGameType = GameType.GameUnknown
            playerService.postToClient(
                playerActorState,
                MobaMatchStartResp.newBuilder()
                    .setCode(centerMobaMatchStartAnswer?.code ?: ErrorCode.ErrServerBusy)
                    .setQueueSize(centerMobaMatchStartAnswer?.queueSize ?: 0)
                    .build(),
            )
            return
        }

        // 4. 同步豆子榜与客户端资产，并回发入队成功响应
        if (entryFee > 0L) {
            rankService.syncPlayerRank(playerActorState.dbPlayer)
            playerService.postPlayerInfoSync(playerActorState)
        }
        playerService.postToClient(
            playerActorState,
            MobaMatchStartResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setQueueSize(centerMobaMatchStartAnswer.queueSize)
                .build(),
        )
    }

    /*
     功能：取消 5v5 真人公共匹配，Center 确认移出后在 PlayerActor 串行全额退还入场豆。
     */
    suspend fun handleMatchCancel(playerActor: PlayerActor) {
        // 1. 校验玩家当前处于 MOBA 匹配队列中
        val playerActorState = playerActor.state
        if (playerActorState.matchingGameType != GameType.GameMoba) {
            playerService.postToClient(playerActorState, MobaMatchCancelResp.newBuilder().setCode(ErrorCode.MatchNotInQueue).build())
            return
        }
        // 2. 请求 Center 移出匹配队列
        val centerMobaMatchCancelAnswer = Cluster.callCenter { stub ->
            stub.mobaMatchCancel(
                CenterMobaMatchCancelAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
        if (centerMobaMatchCancelAnswer == null) {
            playerService.postToClient(playerActorState, MobaMatchCancelResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
            return
        }
        // 3. 确认移出后清理排队态、退还预扣入场豆并同步客户端与榜单
        if (centerMobaMatchCancelAnswer.removed) {
            playerActorState.matchingGameType = GameType.GameUnknown
            if (centerMobaMatchCancelAnswer.refundBeans > 0L) {
                playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + centerMobaMatchCancelAnswer.refundBeans)
                rankService.syncPlayerRank(playerActorState.dbPlayer)
                playerService.postPlayerInfoSync(playerActorState)
            }
        }
        playerService.postToClient(playerActorState, MobaMatchCancelResp.newBuilder().setCode(centerMobaMatchCancelAnswer.code).build())
    }

    /*
     功能：在 PlayerActor 邮箱内受理 Center 的英雄峡谷匹配/人机/约战开局通知，绑定房间并推送给客户端。
     */
    fun applyMobaMatchAssignment(
        playerActor: PlayerActor,
        gameMobaMatchSuccessAsk: GameMobaMatchSuccessAsk,
    ) {
        // 1. 校验 Actor 状态并清理排队态、绑定 MOBA 对局房间
        if (!playerActor.hasState()) {
            return
        }
        val playerActorState = playerActor.state
        playerActorState.matchingGameType = GameType.GameUnknown
        playerActorState.matchingTierId = 0
        playerActorState.activeGameType = GameType.GameMoba
        playerActorState.roomId = gameMobaMatchSuccessAsk.roomId
        playerActorState.roomNodeId = NodeId(gameMobaMatchSuccessAsk.roomNodeId)

        // 2. 下发开局通知推送给客户端
        playerService.postToClient(
            playerActorState,
            MobaMatchSuccessPush.newBuilder()
                .setRoomId(gameMobaMatchSuccessAsk.roomId)
                .setModeType(gameMobaMatchSuccessAsk.modeType)
                .setMySeat(gameMobaMatchSuccessAsk.mySeat)
                .setMyTeam(gameMobaMatchSuccessAsk.myTeam)
                .build(),
        )
    }
}
