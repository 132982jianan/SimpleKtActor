package game.game.modules.auction.manager

import game.common.modules.auction.config.AuctionConfigModule
import game.common.modules.event.EventService
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.event.model.PlayerAuctionTradedEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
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
    suspend fun handleAuctionList(playerActor: PlayerActor, auctionListReq: AuctionListReq) {
        val playerActorState = playerActor.state
        val centerAuctionListAsk = CenterAuctionListAsk.newBuilder()
            .setPlayerId(playerActorState.playerId)
            .setRequest(auctionListReq)
            .build()
        val centerAuctionListAnswer = Cluster.callCenter { stub ->
            stub.auctionList(centerAuctionListAsk)
        }
        val auctionListResp = centerAuctionListAnswer?.response
            ?: AuctionListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, auctionListResp)
    }

    /*
     功能：校验状态与积分后预扣积分并请求 Center 登记上架，失败时自动回滚积分。
     */
    suspend fun handleAuctionCreate(playerActor: PlayerActor, auctionCreateReq: AuctionCreateReq) {
        // 1. 校验玩家当前不处于对局/匹配中，且上架积分在配置范围与持有余额内
        val playerActorState = playerActor.state
        if (isBusyInGame(playerActorState)) {
            playerService.postToClient(
                playerActorState,
                AuctionCreateResp.newBuilder()
                    .setCode(ErrorCode.AuctionBusyInGame)
                    .setCurrentScore(playerActorState.dbPlayer.score)
                    .build(),
            )
            return
        }

        val sellScore = auctionCreateReq.score
        if (sellScore !in AuctionConfigModule.minScore..AuctionConfigModule.maxScore) {
            playerService.postToClient(
                playerActorState,
                AuctionCreateResp.newBuilder()
                    .setCode(ErrorCode.AuctionScoreOutOfRange)
                    .setCurrentScore(playerActorState.dbPlayer.score)
                    .build(),
            )
            return
        }

        if (playerActorState.dbPlayer.score < sellScore) {
            playerService.postToClient(
                playerActorState,
                AuctionCreateResp.newBuilder()
                    .setCode(ErrorCode.AuctionScoreNotEnough)
                    .setCurrentScore(playerActorState.dbPlayer.score)
                    .build(),
            )
            return
        }

        // 2. 在 PlayerActor 内串行预扣积分并请求 Center 登记挂单，失败时原路回滚积分
        // 先在 PlayerActor 串行预扣积分，防止并发重复挂单导致积分超卖。
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(score = playerActorState.dbPlayer.score - sellScore)

        val centerAuctionCreateAsk = CenterAuctionCreateAsk.newBuilder()
            .setPlayerId(playerActorState.playerId)
            .setNickname(playerActorState.dbPlayer.nickname)
            .setScore(sellScore)
            .build()
        val centerAuctionCreateAnswer = Cluster.callCenter { stub ->
            stub.auctionCreate(centerAuctionCreateAsk)
        }

        if (centerAuctionCreateAnswer == null || centerAuctionCreateAnswer.code != ErrorCode.ErrOk) {
            // Center 校验失败或不可用，原路退回预扣积分。
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(score = playerActorState.dbPlayer.score + sellScore)
            val failCode = centerAuctionCreateAnswer?.code ?: ErrorCode.ErrServerBusy
            playerService.postToClient(
                playerActorState,
                AuctionCreateResp.newBuilder()
                    .setCode(failCode)
                    .setCurrentScore(playerActorState.dbPlayer.score)
                    .build(),
            )
            return
        }

        // 3. 挂单成功后立即存盘、同步资产与排行榜并返回客户端响应
        playerService.saveChangedProfile(playerActorState)
        playerService.postPlayerInfoSync(playerActorState)
        playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        playerService.postToClient(
            playerActorState,
            AuctionCreateResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setItem(centerAuctionCreateAnswer.item)
                .setCurrentScore(playerActorState.dbPlayer.score)
                .build(),
        )
        rankService.syncPlayerRank(playerActorState.dbPlayer)
    }

    /*
     功能：请求 Center 原子下架本人商品，确认移除后将对应积分退回玩家主档并刷新积分榜。
     */
    suspend fun handleAuctionCancel(playerActor: PlayerActor, auctionCancelReq: AuctionCancelReq) {
        // 1. 校验玩家空闲状态与商品 ID 合法性
        val playerActorState = playerActor.state
        if (isBusyInGame(playerActorState)) {
            playerService.postToClient(
                playerActorState,
                AuctionCancelResp.newBuilder()
                    .setCode(ErrorCode.AuctionBusyInGame)
                    .setItemId(auctionCancelReq.itemId)
                    .setCurrentScore(playerActorState.dbPlayer.score)
                    .build(),
            )
            return
        }
        if (auctionCancelReq.itemId <= 0L) {
            playerService.postToClient(
                playerActorState,
                AuctionCancelResp.newBuilder()
                    .setCode(ErrorCode.ErrInvalidParam)
                    .setCurrentScore(playerActorState.dbPlayer.score)
                    .build(),
            )
            return
        }

        // 2. 请求 Center 原子下架该笔挂单
        val centerAuctionCancelAsk = CenterAuctionCancelAsk.newBuilder()
            .setPlayerId(playerActorState.playerId)
            .setItemId(auctionCancelReq.itemId)
            .build()
        val centerAuctionCancelAnswer = Cluster.callCenter { stub ->
            stub.auctionCancel(centerAuctionCancelAsk)
        }
        if (centerAuctionCancelAnswer == null || centerAuctionCancelAnswer.code != ErrorCode.ErrOk) {
            val failCode = centerAuctionCancelAnswer?.code ?: ErrorCode.ErrServerBusy
            playerService.postToClient(
                playerActorState,
                AuctionCancelResp.newBuilder()
                    .setCode(failCode)
                    .setItemId(auctionCancelReq.itemId)
                    .setCurrentScore(playerActorState.dbPlayer.score)
                    .build(),
            )
            return
        }

        // 3. 确认下架后退回积分、立即存盘并同步资产与积分榜
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(score = playerActorState.dbPlayer.score + centerAuctionCancelAnswer.refundedScore)
        playerService.saveChangedProfile(playerActorState)
        playerService.postPlayerInfoSync(playerActorState)
        playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        playerService.postToClient(
            playerActorState,
            AuctionCancelResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setItemId(centerAuctionCancelAnswer.itemId)
                .setRefundedScore(centerAuctionCancelAnswer.refundedScore)
                .setCurrentScore(playerActorState.dbPlayer.score)
                .build(),
        )
        rankService.syncPlayerRank(playerActorState.dbPlayer)
    }

    /*
     功能：校验余额后预扣等额豆子并请求 Center 原子成交，失败回滚豆子，成功后增加积分、刷新双榜并推进交易任务。
     */
    suspend fun handleAuctionBuy(playerActor: PlayerActor, auctionBuyReq: AuctionBuyReq) {
        // 1. 校验玩家空闲状态、购买参数与豆子余额是否充足
        val playerActorState = playerActor.state
        if (isBusyInGame(playerActorState)) {
            playerService.postToClient(
                playerActorState,
                AuctionBuyResp.newBuilder()
                    .setCode(ErrorCode.AuctionBusyInGame)
                    .setCurrentScore(playerActorState.dbPlayer.score)
                    .setCurrentBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (auctionBuyReq.itemId <= 0L || auctionBuyReq.expectedScore <= 0) {
            playerService.postToClient(
                playerActorState,
                AuctionBuyResp.newBuilder()
                    .setCode(ErrorCode.ErrInvalidParam)
                    .setCurrentScore(playerActorState.dbPlayer.score)
                    .setCurrentBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        val costBeans = auctionBuyReq.expectedScore.toLong()
        if (playerActorState.dbPlayer.beans < costBeans) {
            playerService.postToClient(
                playerActorState,
                AuctionBuyResp.newBuilder()
                    .setCode(ErrorCode.BeanNotEnough)
                    .setCurrentScore(playerActorState.dbPlayer.score)
                    .setCurrentBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 2. 串行预扣豆子并向 Center 发起原子购买，失败时回滚豆子
        // 先在 PlayerActor 串行预扣豆子，避免并发购买超支。
        playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans - costBeans)

        val centerAuctionBuyAsk = CenterAuctionBuyAsk.newBuilder()
            .setBuyerPlayerId(playerActorState.playerId)
            .setBuyerNickname(playerActorState.dbPlayer.nickname)
            .setItemId(auctionBuyReq.itemId)
            .setExpectedScore(auctionBuyReq.expectedScore)
            .build()
        val centerAuctionBuyAnswer = Cluster.callCenter { stub ->
            stub.auctionBuy(centerAuctionBuyAsk)
        }

        if (centerAuctionBuyAnswer == null || centerAuctionBuyAnswer.code != ErrorCode.ErrOk) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + costBeans)
            val failCode = centerAuctionBuyAnswer?.code ?: ErrorCode.ErrServerBusy
            playerService.postToClient(
                playerActorState,
                AuctionBuyResp.newBuilder()
                    .setCode(failCode)
                    .setCurrentScore(playerActorState.dbPlayer.score)
                    .setCurrentBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 3. 成交后增加买家积分、派发交易任务事件、立即存盘并同步客户端与双榜
        val soldRecord = centerAuctionBuyAnswer.record
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(score = playerActorState.dbPlayer.score + soldRecord.score)
        eventService.sendEventData(
            PlayerAuctionTradedEventData(
                playerActorState = playerActorState,
                tradeCount = 1,
                tradedAtMillis = soldRecord.soldAtMillis,
            ),
        )
        playerService.saveChangedProfile(playerActorState)
        playerService.postPlayerInfoSync(playerActorState)
        playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        playerService.postToClient(
            playerActorState,
            AuctionBuyResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setRecord(soldRecord)
                .setCurrentScore(playerActorState.dbPlayer.score)
                .setCurrentBeans(playerActorState.dbPlayer.beans)
                .build(),
        )
        rankService.syncPlayerRank(playerActorState.dbPlayer)
    }

    /*
     功能：在在线卖家的 PlayerActor 邮箱内自动发放售出豆子收益、推进交易任务、立即存盘并推送成交通知。
     */
    suspend fun handleAuctionSellerPayout(
        playerActor: PlayerActor,
        gameAuctionSellerPayoutAsk: GameAuctionSellerPayoutAsk,
    ): GameAuctionSellerPayoutAnswer {
        // 1. 校验玩家 Actor 在线状态与成交豆子金额
        if (!playerActor.hasState()) {
            return GameAuctionSellerPayoutAnswer.newBuilder().setOk(false).build()
        }
        val playerActorState = playerActor.state
        val soldRecord = gameAuctionSellerPayoutAsk.record
        if (soldRecord.beans <= 0L) {
            return GameAuctionSellerPayoutAnswer.newBuilder().setOk(true).build()
        }

        // 2. 为卖家发放豆子收益、触发交易事件并立即落库
        playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + soldRecord.beans)
        eventService.sendEventData(
            PlayerAuctionTradedEventData(
                playerActorState = playerActorState,
                tradeCount = 1,
                tradedAtMillis = soldRecord.soldAtMillis,
            ),
        )
        playerService.saveChangedProfile(playerActorState)
        // 3. 同步资产、推送售出通知并刷新排行榜
        playerService.postPlayerInfoSync(playerActorState)
        playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        playerService.postToClient(
            playerActorState,
            AuctionSoldPush.newBuilder()
                .addRecords(soldRecord)
                .setTotalBeans(soldRecord.beans)
                .setOfflineSettled(false)
                .build(),
        )
        rankService.syncPlayerRank(playerActorState.dbPlayer)
        return GameAuctionSellerPayoutAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：玩家登录同步完成后自动向 Center 认领离线期间售出的待结豆子收益并入账推送。
     */
    suspend fun handleLoginClaimPendingPayout(playerActorState: PlayerActorState) {
        // 1. 向 Center 认领该玩家离线期间产生的待结拍卖收益记录
        val centerAuctionClaimPendingAnswer = Cluster.callCenter { stub ->
            stub.auctionClaimPendingPayout(
                CenterAuctionClaimPendingAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        } ?: return

        val pendingRecords = centerAuctionClaimPendingAnswer.recordsList
        if (pendingRecords.isEmpty()) {
            return
        }

        // 2. 汇总豆子收益入账、补发交易任务事件并存盘，异常时通知 Center 释放结算占用
        val recordIds = pendingRecords.map { it.recordId }
        val totalBeans = pendingRecords.sumOf { it.beans }
        try {
            playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + totalBeans)
            for (record in pendingRecords) {
                eventService.sendEventData(
                    PlayerAuctionTradedEventData(
                        playerActorState = playerActorState,
                        tradeCount = 1,
                        tradedAtMillis = record.soldAtMillis,
                    ),
                )
            }
            playerService.saveChangedProfile(playerActorState)
        } catch (exception: Exception) {
            logger.warn(exception) { "离线拍卖收益入账失败，释放 Center 结算占用: playerId=${playerActorState.playerId}, recordIds=$recordIds" }
            Cluster.postCenter { stub ->
                stub.auctionConfirmPendingPayout(
                    CenterAuctionConfirmPendingAsk.newBuilder()
                        .setPlayerId(playerActorState.playerId)
                        .addAllRecordIds(recordIds)
                        .setSettled(false)
                        .build(),
                )
            }
            throw exception
        }

        // 3. 向 Center 确认收益已结算完成
        val centerAuctionConfirmPendingAnswer = Cluster.callCenter { stub ->
            stub.auctionConfirmPendingPayout(
                CenterAuctionConfirmPendingAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .addAllRecordIds(recordIds)
                    .setSettled(true)
                    .build(),
            )
        }
        if (centerAuctionConfirmPendingAnswer?.ok != true) {
            logger.warn { "确认离线拍卖收益已结算未收到成功回执: playerId=${playerActorState.playerId}, recordIds=$recordIds" }
        }

        // 4. 同步资产与排行榜并向客户端推送离线成交到账通知
        playerService.postPlayerInfoSync(playerActorState)
        playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        playerService.postToClient(
            playerActorState,
            AuctionSoldPush.newBuilder()
                .addAllRecords(pendingRecords)
                .setTotalBeans(totalBeans)
                .setOfflineSettled(true)
                .build(),
        )
        rankService.syncPlayerRank(playerActorState.dbPlayer)
    }

    private fun isBusyInGame(playerActorState: PlayerActorState): Boolean {
        return playerActorState.isInAnyMatchQueue || playerActorState.roomId != null
    }
}
