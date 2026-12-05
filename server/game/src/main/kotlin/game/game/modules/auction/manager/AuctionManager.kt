package game.game.modules.auction.manager

import game.common.actor.Actor
import game.common.modules.auction.config.AuctionConfigModule
import game.common.modules.event.EventService
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.event.model.PlayerAuctionTradedEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.model.PlayerActorId
import game.game.modules.rank.RankService
import game.proto.AuctionBuyReq
import game.proto.AuctionBuyResp
import game.proto.AuctionCancelReq
import game.proto.AuctionCancelResp
import game.proto.AuctionCreateReq
import game.proto.AuctionCreateResp
import game.proto.AuctionListReq
import game.proto.AuctionListResp
import game.proto.AuctionSoldPush
import game.proto.ErrorCode
import game.rpc.proto.CenterAuctionBuyAsk
import game.rpc.proto.CenterAuctionCancelAsk
import game.rpc.proto.CenterAuctionClaimPendingAsk
import game.rpc.proto.CenterAuctionConfirmPendingAsk
import game.rpc.proto.CenterAuctionCreateAsk
import game.rpc.proto.CenterAuctionListAsk
import game.rpc.proto.GameAuctionSellerPayoutAnswer
import game.rpc.proto.GameAuctionSellerPayoutAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：Game 拍卖行业务管理器，在 PlayerActor 邮箱内串行维护玩家积分/豆子预扣回滚、在线自动到账、登录离线补偿与任务触发。
 */
object AuctionManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：查询全服在售列表、本人挂单与公共成交记录（匹配或对局中亦允许浏览）。
     */
    suspend fun handleAuctionList(player: Player, request: AuctionListReq) {
        val centerAsk = CenterAuctionListAsk.newBuilder()
            .setPlayerId(player.playerId)
            .setRequest(request)
            .build()
        val centerAnswer = Cluster.callCenter { stub ->
            stub.auctionList(centerAsk)
        }
        val response = centerAnswer?.response
            ?: AuctionListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：校验状态与积分后预扣积分并请求 Center 登记上架，失败时自动回滚积分。
     */
    suspend fun handleAuctionCreate(player: Player, request: AuctionCreateReq) {
        if (isBusyInGame(player)) {
            playerService.postToClient(
                player,
                AuctionCreateResp.newBuilder()
                    .setCode(ErrorCode.AuctionBusyInGame)
                    .setCurrentScore(player.dbPlayer.score)
                    .build(),
            )
            return
        }

        val sellScore = request.score
        if (sellScore !in AuctionConfigModule.minScore..AuctionConfigModule.maxScore) {
            playerService.postToClient(
                player,
                AuctionCreateResp.newBuilder()
                    .setCode(ErrorCode.AuctionScoreOutOfRange)
                    .setCurrentScore(player.dbPlayer.score)
                    .build(),
            )
            return
        }

        if (player.dbPlayer.score < sellScore) {
            playerService.postToClient(
                player,
                AuctionCreateResp.newBuilder()
                    .setCode(ErrorCode.AuctionScoreNotEnough)
                    .setCurrentScore(player.dbPlayer.score)
                    .build(),
            )
            return
        }

        // 先在 PlayerActor 串行预扣积分，防止并发重复挂单导致积分超卖。
        player.dbPlayer = player.dbPlayer.copy(score = player.dbPlayer.score - sellScore)

        val centerAsk = CenterAuctionCreateAsk.newBuilder()
            .setPlayerId(player.playerId)
            .setNickname(player.dbPlayer.nickname)
            .setScore(sellScore)
            .build()
        val centerAnswer = Cluster.callCenter { stub ->
            stub.auctionCreate(centerAsk)
        }

        if (centerAnswer == null || centerAnswer.code != ErrorCode.ErrOk) {
            // Center 校验失败或不可用，原路退回预扣积分。
            player.dbPlayer = player.dbPlayer.copy(score = player.dbPlayer.score + sellScore)
            val failCode = centerAnswer?.code ?: ErrorCode.ErrServerBusy
            playerService.postToClient(
                player,
                AuctionCreateResp.newBuilder()
                    .setCode(failCode)
                    .setCurrentScore(player.dbPlayer.score)
                    .build(),
            )
            return
        }

        playerService.saveChangedProfile(player)
        playerService.postPlayerInfoSync(player)
        playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
        playerService.postToClient(
            player,
            AuctionCreateResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setItem(centerAnswer.item)
                .setCurrentScore(player.dbPlayer.score)
                .build(),
        )
        rankService.syncPlayerRank(player.dbPlayer)
    }

    /*
     功能：请求 Center 原子下架本人商品，确认移除后将对应积分退回玩家主档并刷新积分榜。
     */
    suspend fun handleAuctionCancel(player: Player, request: AuctionCancelReq) {
        if (isBusyInGame(player)) {
            playerService.postToClient(
                player,
                AuctionCancelResp.newBuilder()
                    .setCode(ErrorCode.AuctionBusyInGame)
                    .setItemId(request.itemId)
                    .setCurrentScore(player.dbPlayer.score)
                    .build(),
            )
            return
        }
        if (request.itemId <= 0L) {
            playerService.postToClient(
                player,
                AuctionCancelResp.newBuilder()
                    .setCode(ErrorCode.ErrInvalidParam)
                    .setCurrentScore(player.dbPlayer.score)
                    .build(),
            )
            return
        }

        val centerAsk = CenterAuctionCancelAsk.newBuilder()
            .setPlayerId(player.playerId)
            .setItemId(request.itemId)
            .build()
        val centerAnswer = Cluster.callCenter { stub ->
            stub.auctionCancel(centerAsk)
        }
        if (centerAnswer == null || centerAnswer.code != ErrorCode.ErrOk) {
            val failCode = centerAnswer?.code ?: ErrorCode.ErrServerBusy
            playerService.postToClient(
                player,
                AuctionCancelResp.newBuilder()
                    .setCode(failCode)
                    .setItemId(request.itemId)
                    .setCurrentScore(player.dbPlayer.score)
                    .build(),
            )
            return
        }

        player.dbPlayer = player.dbPlayer.copy(score = player.dbPlayer.score + centerAnswer.refundedScore)
        playerService.saveChangedProfile(player)
        playerService.postPlayerInfoSync(player)
        playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
        playerService.postToClient(
            player,
            AuctionCancelResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setItemId(centerAnswer.itemId)
                .setRefundedScore(centerAnswer.refundedScore)
                .setCurrentScore(player.dbPlayer.score)
                .build(),
        )
        rankService.syncPlayerRank(player.dbPlayer)
    }

    /*
     功能：校验余额后预扣等额豆子并请求 Center 原子成交，失败回滚豆子，成功后增加积分、刷新双榜并推进交易任务。
     */
    suspend fun handleAuctionBuy(player: Player, request: AuctionBuyReq) {
        if (isBusyInGame(player)) {
            playerService.postToClient(
                player,
                AuctionBuyResp.newBuilder()
                    .setCode(ErrorCode.AuctionBusyInGame)
                    .setCurrentScore(player.dbPlayer.score)
                    .setCurrentBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (request.itemId <= 0L || request.expectedScore <= 0) {
            playerService.postToClient(
                player,
                AuctionBuyResp.newBuilder()
                    .setCode(ErrorCode.ErrInvalidParam)
                    .setCurrentScore(player.dbPlayer.score)
                    .setCurrentBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        val costBeans = request.expectedScore.toLong()
        if (player.dbPlayer.beans < costBeans) {
            playerService.postToClient(
                player,
                AuctionBuyResp.newBuilder()
                    .setCode(ErrorCode.BeanNotEnough)
                    .setCurrentScore(player.dbPlayer.score)
                    .setCurrentBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 先在 PlayerActor 串行预扣豆子，避免并发购买超支。
        player.dbPlayer = player.dbPlayer.copy(beans = player.dbPlayer.beans - costBeans)

        val centerAsk = CenterAuctionBuyAsk.newBuilder()
            .setBuyerPlayerId(player.playerId)
            .setBuyerNickname(player.dbPlayer.nickname)
            .setItemId(request.itemId)
            .setExpectedScore(request.expectedScore)
            .build()
        val centerAnswer = Cluster.callCenter { stub ->
            stub.auctionBuy(centerAsk)
        }

        if (centerAnswer == null || centerAnswer.code != ErrorCode.ErrOk) {
            player.dbPlayer = player.dbPlayer.copy(beans = player.dbPlayer.beans + costBeans)
            val failCode = centerAnswer?.code ?: ErrorCode.ErrServerBusy
            playerService.postToClient(
                player,
                AuctionBuyResp.newBuilder()
                    .setCode(failCode)
                    .setCurrentScore(player.dbPlayer.score)
                    .setCurrentBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        val soldRecord = centerAnswer.record
        player.dbPlayer = player.dbPlayer.copy(score = player.dbPlayer.score + soldRecord.score)
        eventService.sendEventData(
            PlayerAuctionTradedEventData(
                player = player,
                tradeCount = 1,
                tradedAtMillis = soldRecord.soldAtMillis,
            ),
        )
        playerService.saveChangedProfile(player)
        playerService.postPlayerInfoSync(player)
        playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
        playerService.postToClient(
            player,
            AuctionBuyResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setRecord(soldRecord)
                .setCurrentScore(player.dbPlayer.score)
                .setCurrentBeans(player.dbPlayer.beans)
                .build(),
        )
        rankService.syncPlayerRank(player.dbPlayer)
    }

    /*
     功能：在在线卖家的 PlayerActor 邮箱内自动发放售出豆子收益、推进交易任务、立即存盘并推送成交通知。
     */
    suspend fun handleAuctionSellerPayout(
        actor: Actor<PlayerActorId, Player>,
        ask: GameAuctionSellerPayoutAsk,
    ): GameAuctionSellerPayoutAnswer {
        if (!actor.hasState()) {
            return GameAuctionSellerPayoutAnswer.newBuilder().setOk(false).build()
        }
        val player = actor.state
        val soldRecord = ask.record
        if (soldRecord.beans <= 0L) {
            return GameAuctionSellerPayoutAnswer.newBuilder().setOk(true).build()
        }

        player.dbPlayer = player.dbPlayer.copy(beans = player.dbPlayer.beans + soldRecord.beans)
        eventService.sendEventData(
            PlayerAuctionTradedEventData(
                player = player,
                tradeCount = 1,
                tradedAtMillis = soldRecord.soldAtMillis,
            ),
        )
        playerService.saveChangedProfile(player)
        playerService.postPlayerInfoSync(player)
        playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
        playerService.postToClient(
            player,
            AuctionSoldPush.newBuilder()
                .addRecords(soldRecord)
                .setTotalBeans(soldRecord.beans)
                .setOfflineSettled(false)
                .build(),
        )
        rankService.syncPlayerRank(player.dbPlayer)
        return GameAuctionSellerPayoutAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：玩家登录同步完成后自动向 Center 认领离线期间售出的待结豆子收益并入账推送。
     */
    suspend fun handleLoginClaimPendingPayout(player: Player) {
        val claimAnswer = Cluster.callCenter { stub ->
            stub.auctionClaimPendingPayout(
                CenterAuctionClaimPendingAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        } ?: return

        val pendingRecords = claimAnswer.recordsList
        if (pendingRecords.isEmpty()) {
            return
        }

        val recordIds = pendingRecords.map { it.recordId }
        val totalBeans = pendingRecords.sumOf { it.beans }
        try {
            player.dbPlayer = player.dbPlayer.copy(beans = player.dbPlayer.beans + totalBeans)
            for (record in pendingRecords) {
                eventService.sendEventData(
                    PlayerAuctionTradedEventData(
                        player = player,
                        tradeCount = 1,
                        tradedAtMillis = record.soldAtMillis,
                    ),
                )
            }
            playerService.saveChangedProfile(player)
        } catch (ex: Exception) {
            logger.warn(ex) { "离线拍卖收益入账失败，释放 Center 结算占用: playerId=${player.playerId}, recordIds=$recordIds" }
            Cluster.postCenter { stub ->
                stub.auctionConfirmPendingPayout(
                    CenterAuctionConfirmPendingAsk.newBuilder()
                        .setPlayerId(player.playerId)
                        .addAllRecordIds(recordIds)
                        .setSettled(false)
                        .build(),
                )
            }
            throw ex
        }

        val confirmAnswer = Cluster.callCenter { stub ->
            stub.auctionConfirmPendingPayout(
                CenterAuctionConfirmPendingAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .addAllRecordIds(recordIds)
                    .setSettled(true)
                    .build(),
            )
        }
        if (confirmAnswer?.ok != true) {
            logger.warn { "确认离线拍卖收益已结算未收到成功回执: playerId=${player.playerId}, recordIds=$recordIds" }
        }

        playerService.postPlayerInfoSync(player)
        playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
        playerService.postToClient(
            player,
            AuctionSoldPush.newBuilder()
                .addAllRecords(pendingRecords)
                .setTotalBeans(totalBeans)
                .setOfflineSettled(true)
                .build(),
        )
        rankService.syncPlayerRank(player.dbPlayer)
    }

    private fun isBusyInGame(player: Player): Boolean {
        return player.isInAnyMatchQueue || player.roomId != null
    }
}
