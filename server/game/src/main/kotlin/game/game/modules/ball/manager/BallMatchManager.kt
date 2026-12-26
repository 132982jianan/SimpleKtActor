package game.game.modules.ball.manager

import game.common.context.NodeContext
import game.common.modules.ball.config.BallConfigModule
import game.common.modules.item.config.ItemConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.item.ItemService
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.rank.RankService
import game.proto.BallMatchCancelResp
import game.proto.BallMatchStartReq
import game.proto.BallMatchStartResp
import game.proto.BallMatchSuccessPush
import game.proto.BallTierInfo
import game.proto.BallTierListResp
import game.proto.ErrorCode
import game.proto.GameType
import game.rpc.proto.CenterBallMatchCancelAsk
import game.rpc.proto.CenterBallMatchStartAsk
import game.rpc.proto.CenterBallTierStatsAsk
import game.rpc.proto.GameBallMatchSuccessAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：Game 侧球球大作战场次查询、门票预扣与质量加成券消费/回滚、六玩法互斥守门与匹配成功房间绑定管理器。
 */
object BallMatchManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：查询已开放的球球场次列表、实时排队/在玩人数、今日免费领奖次数与质量加成券持有状态。
     */
    suspend fun handleTierList(playerActor: PlayerActor) {
        // 1. 查询 Center 各球球场次实时排队/在玩人数，并计算玩家今日免费领奖已用次数
        val playerActorState = playerActor.state
        val centerBallTierStatsAnswer = Cluster.callCenter { stub ->
            stub.ballTierStats(CenterBallTierStatsAsk.getDefaultInstance())
        }
        val today = GameClock.today()
        val usedToday = if (playerActorState.dbPlayer.ballFreeRewardDay == today) {
            playerActorState.dbPlayer.ballFreeRewardCount
        } else {
            0
        }
        // 2. 组装个人领奖额度、质量加成状态及各开放场次配置与实时人数
        val ballTierListRespBuilder = BallTierListResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setFreeRewardUsedToday(usedToday)
            .setFreeRewardDailyLimit(BallConfigModule.freeDailyRewardLimit)
            .setPendingBallBoostMass(playerActorState.dbPlayer.pendingBallBoostMass)
            .setBoostVoucherCount(itemService.getItemCount(playerActorState, BallConfigModule.BOOST_VOUCHER_ITEM_ID))

        for (tierConfig in BallConfigModule.enabledTierList) {
            val rewardDescription = when (tierConfig.tierId) {
                1 -> "冠军 +40 豆 + 木质宝箱（每日限领 ${BallConfigModule.freeDailyRewardLimit} 次，不动积分）"
                2 -> "冠军 +180 豆 +25 积分 + 白银宝箱"
                else -> "冠军 +700 豆 +40 积分 + 黄金宝箱"
            }
            ballTierListRespBuilder.addTiers(
                BallTierInfo.newBuilder()
                    .setTierId(tierConfig.tierId)
                    .setTierName(tierConfig.tierName)
                    .setEntryBeans(tierConfig.entryBeans)
                    .setMinBeans(tierConfig.minBeans)
                    .setRoundDurationSec(tierConfig.roundDurationSec)
                    .setTargetPlayerCount(tierConfig.targetPlayerCount)
                    .setMapSize(tierConfig.mapSize)
                    .setQueueCount(centerBallTierStatsAnswer?.getTierId2QueueCountMapOrDefault(tierConfig.tierId, 0) ?: 0)
                    .setPlayingCount(centerBallTierStatsAnswer?.getTierId2PlayingCountMapOrDefault(tierConfig.tierId, 0) ?: 0)
                    .setRewardDesc(rewardDescription)
                    .build(),
            )
        }
        // 3. 下发球球场次列表响应给客户端
        playerService.postToClient(playerActorState, ballTierListRespBuilder.build())
    }

    /*
     功能：串行校验六玩法互斥、余额与质量加成券，无锁预扣门票豆与加成后向 Center 发起球球匹配，失败自动原地全额回滚。
     */
    suspend fun handleMatchStart(playerActor: PlayerActor, ballMatchStartReq: BallMatchStartReq) {
        // 1. 校验场次配置、玩法互斥锁及最低入场豆子门槛
        val playerActorState = playerActor.state
        val tierConfig = BallConfigModule.getEnabledTier(ballMatchStartReq.tierId)
        if (tierConfig == null) {
            playerService.postToClient(playerActorState, BallMatchStartResp.newBuilder().setCode(ErrorCode.BallTierNotFound).build())
            return
        }
        if (playerActorState.activeGameType != GameType.GameUnknown || playerActorState.roomId != null) {
            playerService.postToClient(playerActorState, BallMatchStartResp.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build())
            return
        }
        if (playerActorState.isInAnyMatchQueue) {
            playerService.postToClient(playerActorState, BallMatchStartResp.newBuilder().setCode(ErrorCode.MatchAlreadyInQueue).build())
            return
        }
        if (playerActorState.dbPlayer.beans < tierConfig.minBeans || playerActorState.dbPlayer.beans < tierConfig.entryBeans) {
            playerService.postToClient(playerActorState, BallMatchStartResp.newBuilder().setCode(ErrorCode.BeanNotEnough).build())
            return
        }

        // 2. 预扣开局质量加成券与门票豆，并登记本地球球匹配态
        // 处理开局质量加成：若已提前在背包激活则自动带入；若未激活但勾选了 useBoostVoucher 且背包有券，则现场消耗 1 张券
        var boostMass = playerActorState.dbPlayer.pendingBallBoostMass
        var consumedFromBag = false
        if (boostMass <= 0 && ballMatchStartReq.useBoostVoucher) {
            val voucherConfig = ItemConfigModule.getItemConfig(BallConfigModule.BOOST_VOUCHER_ITEM_ID)
            if (voucherConfig != null && itemService.costItems(playerActorState, mapOf(BallConfigModule.BOOST_VOUCHER_ITEM_ID to 1L))) {
                boostMass = voucherConfig.effectParam1.toInt()
                consumedFromBag = true
            }
        } else if (boostMass > 0) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(pendingBallBoostMass = 0)
        }

        val entryBeans = tierConfig.entryBeans
        if (entryBeans > 0L) {
            itemService.costItems(playerActorState, mapOf(ItemConfigModule.ITEM_BEANS to entryBeans))
        }
        playerActorState.matchingGameType = GameType.GameBall
        playerActorState.matchingTierId = tierConfig.tierId

        // 3. 请求 Center 加入球球匹配队列，失败时全额回滚门票豆与质量加成
        val centerBallMatchStartAnswer = Cluster.callCenter { stub ->
            stub.ballMatchStart(
                CenterBallMatchStartAsk.newBuilder()
                    .setBrief(playerActorState.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setTierId(tierConfig.tierId)
                    .setBoostMass(boostMass)
                    .setEntryBeans(entryBeans)
                    .build(),
            )
        }

        if (centerBallMatchStartAnswer == null || !centerBallMatchStartAnswer.hasResponse() || centerBallMatchStartAnswer.response.code != ErrorCode.ErrOk) {
            // 远端校验失败或超时：立即原地全额回滚门票豆与质量加成
            playerActorState.matchingGameType = GameType.GameUnknown
            playerActorState.matchingTierId = 0
            if (entryBeans > 0L) {
                itemService.addItems(playerActorState, mapOf(ItemConfigModule.ITEM_BEANS to entryBeans))
            }
            if (consumedFromBag) {
                itemService.addItems(playerActorState, mapOf(BallConfigModule.BOOST_VOUCHER_ITEM_ID to 1L))
            } else if (boostMass > 0) {
                itemService.restorePendingBallBoost(playerActorState, boostMass)
            }
            val failBallMatchStartResp = centerBallMatchStartAnswer?.response
                ?: BallMatchStartResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
            playerService.postToClient(playerActorState, failBallMatchStartResp)
            return
        }

        // 4. 入队成功后同步资产、排行榜并返回匹配响应
        if (entryBeans > 0L || boostMass > 0) {
            playerService.postPlayerInfoSync(playerActorState)
            playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
            if (entryBeans > 0L) {
                rankService.syncPlayerRank(playerActorState.dbPlayer)
            }
        }
        playerService.postToClient(playerActorState, centerBallMatchStartAnswer.response)
    }

    /*
     功能：向 Center 申请取消球球匹配，仅在 Center 确认移出队列后全额退回门票豆与开局质量加成。
     */
    suspend fun handleMatchCancel(playerActor: PlayerActor) {
        // 1. 校验玩家当前处于球球匹配队列中
        val playerActorState = playerActor.state
        if (playerActorState.matchingGameType != GameType.GameBall) {
            playerService.postToClient(playerActorState, BallMatchCancelResp.newBuilder().setCode(ErrorCode.MatchNotInQueue).build())
            return
        }
        // 2. 请求 Center 执行退队操作
        val centerBallMatchCancelAnswer = Cluster.callCenter { stub ->
            stub.ballMatchCancel(
                CenterBallMatchCancelAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
        if (centerBallMatchCancelAnswer == null) {
            playerService.postToClient(playerActorState, BallMatchCancelResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
            return
        }
        // 3. 确认移出队列后清理本地匹配态、退回门票豆与加成并下发响应
        if (centerBallMatchCancelAnswer.removed) {
            playerActorState.matchingGameType = GameType.GameUnknown
            playerActorState.matchingTierId = 0
            if (centerBallMatchCancelAnswer.refundBeans > 0L) {
                itemService.addItems(playerActorState, mapOf(ItemConfigModule.ITEM_BEANS to centerBallMatchCancelAnswer.refundBeans))
            }
            if (centerBallMatchCancelAnswer.refundBoost > 0) {
                itemService.restorePendingBallBoost(playerActorState, centerBallMatchCancelAnswer.refundBoost)
            }
            if (centerBallMatchCancelAnswer.refundBeans > 0L || centerBallMatchCancelAnswer.refundBoost > 0) {
                playerService.postPlayerInfoSync(playerActorState)
                playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
                if (centerBallMatchCancelAnswer.refundBeans > 0L) {
                    rankService.syncPlayerRank(playerActorState.dbPlayer)
                }
            }
            playerService.postToClient(
                playerActorState,
                BallMatchCancelResp.newBuilder()
                    .setCode(ErrorCode.ErrOk)
                    .setRefundedBeans(centerBallMatchCancelAnswer.refundBeans)
                    .build(),
            )
        } else {
            playerService.postToClient(
                playerActorState,
                BallMatchCancelResp.newBuilder().setCode(centerBallMatchCancelAnswer.code).build(),
            )
        }
    }

    /*
     功能：在 PlayerActor 邮箱内受理 Center 球球匹配成功通知，绑定房间与 Room 节点并推送 BallMatchSuccessPush。
     */
    fun applyMatchAssignment(playerActor: PlayerActor, gameBallMatchSuccessAsk: GameBallMatchSuccessAsk) {
        // 1. 校验玩家 Actor 在线态，清理匹配态并绑定球球房间及目标 Room 节点
        if (!playerActor.hasState()) {
            return
        }
        val playerActorState = playerActor.state
        playerActorState.matchingGameType = GameType.GameUnknown
        playerActorState.matchingTierId = 0
        playerActorState.activeGameType = GameType.GameBall
        playerActorState.roomId = gameBallMatchSuccessAsk.roomId
        playerActorState.roomNodeId = NodeId(gameBallMatchSuccessAsk.roomNodeId)

        // 2. 向客户端推送球球匹配成功通知
        playerService.postToClient(
            playerActorState,
            BallMatchSuccessPush.newBuilder()
                .setRoomId(gameBallMatchSuccessAsk.roomId)
                .setTierId(gameBallMatchSuccessAsk.tierId)
                .setTierName(gameBallMatchSuccessAsk.tierName)
                .setMapSize(gameBallMatchSuccessAsk.mapSize)
                .setRoundDurationSec(gameBallMatchSuccessAsk.roundDurationSec)
                .build(),
        )
        logger.debug {
            "球球匹配成功绑定房间: playerId=${playerActorState.playerId}, roomId=${gameBallMatchSuccessAsk.roomId}, roomNodeId=${gameBallMatchSuccessAsk.roomNodeId}"
        }
    }
}
