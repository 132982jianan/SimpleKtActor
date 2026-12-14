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
import game.game.modules.player.model.Player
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
    suspend fun handleTierList(player: Player) {
        val stats = Cluster.callCenter { stub ->
            stub.ballTierStats(CenterBallTierStatsAsk.getDefaultInstance())
        }
        val today = GameClock.today()
        val usedToday = if (player.dbPlayer.ballFreeRewardDay == today) {
            player.dbPlayer.ballFreeRewardCount
        } else {
            0
        }
        val builder = BallTierListResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setFreeRewardUsedToday(usedToday)
            .setFreeRewardDailyLimit(BallConfigModule.freeDailyRewardLimit)
            .setPendingBallBoostMass(player.dbPlayer.pendingBallBoostMass)
            .setBoostVoucherCount(itemService.getItemCount(player, BallConfigModule.BOOST_VOUCHER_ITEM_ID))

        for (tier in BallConfigModule.enabledTierList) {
            val rewardDesc = when (tier.tierId) {
                1 -> "冠军 +40 豆 + 木质宝箱（每日限领 ${BallConfigModule.freeDailyRewardLimit} 次，不动积分）"
                2 -> "冠军 +180 豆 +25 积分 + 白银宝箱"
                else -> "冠军 +700 豆 +40 积分 + 黄金宝箱"
            }
            builder.addTiers(
                BallTierInfo.newBuilder()
                    .setTierId(tier.tierId)
                    .setTierName(tier.tierName)
                    .setEntryBeans(tier.entryBeans)
                    .setMinBeans(tier.minBeans)
                    .setRoundDurationSec(tier.roundDurationSec)
                    .setTargetPlayerCount(tier.targetPlayerCount)
                    .setMapSize(tier.mapSize)
                    .setQueueCount(stats?.getTierId2QueueCountMapOrDefault(tier.tierId, 0) ?: 0)
                    .setPlayingCount(stats?.getTierId2PlayingCountMapOrDefault(tier.tierId, 0) ?: 0)
                    .setRewardDesc(rewardDesc)
                    .build(),
            )
        }
        playerService.postToClient(player, builder.build())
    }

    /*
     功能：串行校验六玩法互斥、余额与质量加成券，无锁预扣门票豆与加成后向 Center 发起球球匹配，失败自动原地全额回滚。
     */
    suspend fun handleMatchStart(player: Player, request: BallMatchStartReq) {
        val tierConfig = BallConfigModule.getEnabledTier(request.tierId)
        if (tierConfig == null) {
            playerService.postToClient(player, BallMatchStartResp.newBuilder().setCode(ErrorCode.BallTierNotFound).build())
            return
        }
        if (player.activeGameType != GameType.GameUnknown || player.roomId != null) {
            playerService.postToClient(player, BallMatchStartResp.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build())
            return
        }
        if (player.isInAnyMatchQueue) {
            playerService.postToClient(player, BallMatchStartResp.newBuilder().setCode(ErrorCode.MatchAlreadyInQueue).build())
            return
        }
        if (player.dbPlayer.beans < tierConfig.minBeans || player.dbPlayer.beans < tierConfig.entryBeans) {
            playerService.postToClient(player, BallMatchStartResp.newBuilder().setCode(ErrorCode.BeanNotEnough).build())
            return
        }

        // 处理开局质量加成：若已提前在背包激活则自动带入；若未激活但勾选了 useBoostVoucher 且背包有券，则现场消耗 1 张券
        var boostMass = player.dbPlayer.pendingBallBoostMass
        var consumedFromBag = false
        if (boostMass <= 0 && request.useBoostVoucher) {
            val voucherConfig = ItemConfigModule.getItemConfig(BallConfigModule.BOOST_VOUCHER_ITEM_ID)
            if (voucherConfig != null && itemService.costItems(player, mapOf(BallConfigModule.BOOST_VOUCHER_ITEM_ID to 1L))) {
                boostMass = voucherConfig.effectParam1.toInt()
                consumedFromBag = true
            }
        } else if (boostMass > 0) {
            player.dbPlayer = player.dbPlayer.copy(pendingBallBoostMass = 0)
        }

        val entryBeans = tierConfig.entryBeans
        if (entryBeans > 0L) {
            itemService.costItems(player, mapOf(ItemConfigModule.ITEM_BEANS to entryBeans))
        }
        player.matchingGameType = GameType.GameBall
        player.matchingTierId = tierConfig.tierId

        val answer = Cluster.callCenter { stub ->
            stub.ballMatchStart(
                CenterBallMatchStartAsk.newBuilder()
                    .setBrief(player.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setTierId(tierConfig.tierId)
                    .setBoostMass(boostMass)
                    .setEntryBeans(entryBeans)
                    .build(),
            )
        }

        if (answer == null || !answer.hasResponse() || answer.response.code != ErrorCode.ErrOk) {
            // 远端校验失败或超时：立即原地全额回滚门票豆与质量加成
            player.matchingGameType = GameType.GameUnknown
            player.matchingTierId = 0
            if (entryBeans > 0L) {
                itemService.addItems(player, mapOf(ItemConfigModule.ITEM_BEANS to entryBeans))
            }
            if (consumedFromBag) {
                itemService.addItems(player, mapOf(BallConfigModule.BOOST_VOUCHER_ITEM_ID to 1L))
            } else if (boostMass > 0) {
                itemService.restorePendingBallBoost(player, boostMass)
            }
            val failResp = answer?.response ?: BallMatchStartResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
            playerService.postToClient(player, failResp)
            return
        }

        if (entryBeans > 0L || boostMass > 0) {
            playerService.postPlayerInfoSync(player)
            playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
            if (entryBeans > 0L) {
                rankService.syncPlayerRank(player.dbPlayer)
            }
        }
        playerService.postToClient(player, answer.response)
    }

    /*
     功能：向 Center 申请取消球球匹配，仅在 Center 确认移出队列后全额退回门票豆与开局质量加成。
     */
    suspend fun handleMatchCancel(player: Player) {
        if (player.matchingGameType != GameType.GameBall) {
            playerService.postToClient(player, BallMatchCancelResp.newBuilder().setCode(ErrorCode.MatchNotInQueue).build())
            return
        }
        val answer = Cluster.callCenter { stub ->
            stub.ballMatchCancel(
                CenterBallMatchCancelAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        if (answer == null) {
            playerService.postToClient(player, BallMatchCancelResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
            return
        }
        if (answer.removed) {
            player.matchingGameType = GameType.GameUnknown
            player.matchingTierId = 0
            if (answer.refundBeans > 0L) {
                itemService.addItems(player, mapOf(ItemConfigModule.ITEM_BEANS to answer.refundBeans))
            }
            if (answer.refundBoost > 0) {
                itemService.restorePendingBallBoost(player, answer.refundBoost)
            }
            if (answer.refundBeans > 0L || answer.refundBoost > 0) {
                playerService.postPlayerInfoSync(player)
                playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
                if (answer.refundBeans > 0L) {
                    rankService.syncPlayerRank(player.dbPlayer)
                }
            }
            playerService.postToClient(
                player,
                BallMatchCancelResp.newBuilder()
                    .setCode(ErrorCode.ErrOk)
                    .setRefundedBeans(answer.refundBeans)
                    .build(),
            )
        } else {
            playerService.postToClient(
                player,
                BallMatchCancelResp.newBuilder().setCode(answer.code).build(),
            )
        }
    }

    /*
     功能：在 PlayerActor 邮箱内受理 Center 球球匹配成功通知，绑定房间与 Room 节点并推送 BallMatchSuccessPush。
     */
    fun applyMatchAssignment(actor: PlayerActor, ask: GameBallMatchSuccessAsk) {
        if (!actor.hasState()) {
            return
        }
        val player = actor.state.player
        player.matchingGameType = GameType.GameUnknown
        player.matchingTierId = 0
        player.activeGameType = GameType.GameBall
        player.roomId = ask.roomId
        player.roomNodeId = NodeId(ask.roomNodeId)

        playerService.postToClient(
            player,
            BallMatchSuccessPush.newBuilder()
                .setRoomId(ask.roomId)
                .setTierId(ask.tierId)
                .setTierName(ask.tierName)
                .setMapSize(ask.mapSize)
                .setRoundDurationSec(ask.roundDurationSec)
                .build(),
        )
        logger.debug { "球球匹配成功绑定房间: playerId=${player.playerId}, roomId=${ask.roomId}, roomNodeId=${ask.roomNodeId}" }
    }
}
