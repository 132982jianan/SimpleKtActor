package game.center.modules.auction.manager

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import game.center.modules.auction.model.AuctionActorId
import game.center.modules.auction.model.AuctionActorState
import game.center.modules.player.CenterPlayerService
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.db.DbAuctionItem
import game.common.db.DbAuctionRecord
import game.common.modules.auction.config.AuctionConfigModule
import game.common.modules.id.IdService
import game.common.mongo.Db
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.AuctionListResp
import game.proto.AuctionRecord
import game.proto.AuctionSortType
import game.proto.ErrorCode
import game.rpc.proto.ActorAnswer
import game.rpc.proto.AuctionFinishPayoutAsk
import game.rpc.proto.AuctionInitAsk
import game.rpc.proto.CenterAuctionBuyAnswer
import game.rpc.proto.CenterAuctionBuyAsk
import game.rpc.proto.CenterAuctionCancelAnswer
import game.rpc.proto.CenterAuctionCancelAsk
import game.rpc.proto.CenterAuctionClaimPendingAnswer
import game.rpc.proto.CenterAuctionClaimPendingAsk
import game.rpc.proto.CenterAuctionConfirmPendingAnswer
import game.rpc.proto.CenterAuctionConfirmPendingAsk
import game.rpc.proto.CenterAuctionCreateAnswer
import game.rpc.proto.CenterAuctionCreateAsk
import game.rpc.proto.CenterAuctionListAnswer
import game.rpc.proto.CenterAuctionListAsk
import game.rpc.proto.GameAuctionSellerPayoutAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/*
 功能：Center AuctionActor 串行裁决、MongoDB 持久化与卖家收益自动结算派发管理器。
 */
object AuctionActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    private val logger = KotlinLogging.logger {}

    private var payoutCoroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)

    override fun onInit() {
        payoutCoroutineScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)
    }

    override suspend fun onShutdown() {
        payoutCoroutineScope.cancel()
    }

    /*
     功能：Center 启动时触发 AuctionActor 从 MongoDB 加载在售商品与最近公共成交记录。
     */
    suspend fun callAuctionActorInitFromDatabase() {
        actorManagerService.callProto<AuctionActorId, AuctionInitAsk, ActorAnswer>(
            AuctionActorId,
            AuctionInitAsk.getDefaultInstance(),
        )
    }

    /*
     功能：调用 AuctionActor 查询拍卖市场、我的挂单与公共成交记录。
     */
    suspend fun callAuctionActorList(request: CenterAuctionListAsk): CenterAuctionListAnswer {
        return actorManagerService.callProto(AuctionActorId, request)
            ?: CenterAuctionListAnswer.newBuilder()
                .setResponse(AuctionListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
                .build()
    }

    /*
     功能：调用 AuctionActor 校验单人挂单上限并登记新上架商品。
     */
    suspend fun callAuctionActorCreate(request: CenterAuctionCreateAsk): CenterAuctionCreateAnswer {
        return actorManagerService.callProto(AuctionActorId, request)
            ?: CenterAuctionCreateAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：调用 AuctionActor 校验归属并下架指定在售商品。
     */
    suspend fun callAuctionActorCancel(request: CenterAuctionCancelAsk): CenterAuctionCancelAnswer {
        return actorManagerService.callProto(AuctionActorId, request)
            ?: CenterAuctionCancelAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：调用 AuctionActor 原子完成商品成交，并在成交后异步向在线卖家派发豆子收益。
     */
    suspend fun callAuctionActorBuy(request: CenterAuctionBuyAsk): CenterAuctionBuyAnswer {
        val buyAnswer = actorManagerService.callProto<AuctionActorId, CenterAuctionBuyAsk, CenterAuctionBuyAnswer>(
            AuctionActorId,
            request,
        ) ?: return CenterAuctionBuyAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()

        if (buyAnswer.code == ErrorCode.ErrOk && buyAnswer.hasRecord()) {
            val soldRecord = buyAnswer.record
            val sellerGameNodeId = centerPlayerService.getOnlineGameNodeId(soldRecord.sellerPlayerId)
            if (sellerGameNodeId != null) {
                dispatchSellerPayoutAsync(sellerGameNodeId, soldRecord)
            } else {
                // 卖家离线，释放结算占用标记，等待卖家下次登录自动结算。
                postAuctionActorFinishPayout(listOf(soldRecord.recordId), settled = false)
            }
        }
        return buyAnswer
    }

    /*
     功能：玩家上线时向 AuctionActor 认领该玩家离线期间尚未入账的售出成交记录。
     */
    suspend fun callAuctionActorClaimPending(request: CenterAuctionClaimPendingAsk): CenterAuctionClaimPendingAnswer {
        return actorManagerService.callProto(AuctionActorId, request)
            ?: CenterAuctionClaimPendingAnswer.getDefaultInstance()
    }

    /*
     功能：接收 Game 对待结收益入账结果的确认，通知 AuctionActor 落库标已结或释放占用。
     */
    suspend fun callAuctionActorConfirmPending(request: CenterAuctionConfirmPendingAsk): CenterAuctionConfirmPendingAnswer {
        return actorManagerService.callProto(AuctionActorId, request)
            ?: CenterAuctionConfirmPendingAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：异步向 AuctionActor 投递卖家收益派发完成通知。
     */
    fun postAuctionActorFinishPayout(recordIds: List<Long>, settled: Boolean) {
        if (recordIds.isEmpty()) {
            return
        }
        val finishAsk = AuctionFinishPayoutAsk.newBuilder()
            .addAllRecordIds(recordIds)
            .setSettled(settled)
            .build()
        actorManagerService.postProto(AuctionActorId, finishAsk)
    }

    /*
     功能：在 AuctionActor 邮箱内从 MongoDB 恢复全部在售商品与最近公共成交记录。
     */
    suspend fun handleAuctionInit(actor: Actor<AuctionActorId, AuctionActorState>): ActorAnswer {
        ensureInitialized(actor)
        return ActorAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 AuctionActor 邮箱内查询并排序拍卖市场列表、我的挂单与公共成交记录。
     */
    suspend fun handleAuctionList(
        actor: Actor<AuctionActorId, AuctionActorState>,
        ask: CenterAuctionListAsk,
    ): CenterAuctionListAnswer {
        val state = ensureInitialized(actor)
        val sortType = ask.request.sortType
        val sortedMarketItems = when (sortType) {
            AuctionSortType.AuctionSortScoreAsc -> state.itemId2ItemMap.values.sortedWith(
                compareBy<DbAuctionItem> { it.score }
                    .thenByDescending { it.createdAt.toEpochMilliseconds() }
                    .thenByDescending { it._id },
            )
            AuctionSortType.AuctionSortScoreDesc -> state.itemId2ItemMap.values.sortedWith(
                compareByDescending<DbAuctionItem> { it.score }
                    .thenByDescending { it.createdAt.toEpochMilliseconds() }
                    .thenByDescending { it._id },
            )
            else -> state.itemId2ItemMap.values.sortedWith(
                compareByDescending<DbAuctionItem> { it.createdAt.toEpochMilliseconds() }
                    .thenByDescending { it._id },
            )
        }

        val myActiveItems = state.itemId2ItemMap.values
            .filter { it.sellerPlayerId == ask.playerId }
            .sortedWith(
                compareByDescending<DbAuctionItem> { it.createdAt.toEpochMilliseconds() }
                    .thenByDescending { it._id },
            )

        val recordLimit = AuctionConfigModule.recordLimit
        if (state.recentRecordList.size < recordLimit) {
            val loadedRecords = loadRecentRecordsFromDatabase(recordLimit)
            state.recentRecordList.clear()
            state.recentRecordList.addAll(loadedRecords)
        }
        val visibleRecords = state.recentRecordList.take(recordLimit)

        val respBuilder = AuctionListResp.newBuilder().setCode(ErrorCode.ErrOk)
        for (item in sortedMarketItems) {
            respBuilder.addItems(item.toProto())
        }
        for (myItem in myActiveItems) {
            respBuilder.addMyItems(myItem.toProto())
        }
        for (record in visibleRecords) {
            respBuilder.addRecords(record.toProto())
        }
        return CenterAuctionListAnswer.newBuilder().setResponse(respBuilder.build()).build()
    }

    /*
     功能：在 AuctionActor 邮箱内校验单人同时挂单上限并持久化新上架商品。
     */
    suspend fun handleAuctionCreate(
        actor: Actor<AuctionActorId, AuctionActorState>,
        ask: CenterAuctionCreateAsk,
    ): CenterAuctionCreateAnswer {
        val state = ensureInitialized(actor)
        val minScore = AuctionConfigModule.minScore
        val maxScore = AuctionConfigModule.maxScore
        if (ask.score !in minScore..maxScore) {
            return CenterAuctionCreateAnswer.newBuilder().setCode(ErrorCode.AuctionScoreOutOfRange).build()
        }

        val currentListingCount = state.itemId2ItemMap.values.count { it.sellerPlayerId == ask.playerId }
        if (currentListingCount >= AuctionConfigModule.maxListingsPerPlayer) {
            return CenterAuctionCreateAnswer.newBuilder().setCode(ErrorCode.AuctionListingLimitReached).build()
        }

        val newItemId = idService.newAuctionItemId()
        val newItem = DbAuctionItem(
            _id = newItemId,
            sellerPlayerId = ask.playerId,
            sellerNickname = ask.nickname,
            score = ask.score,
            createdAt = GameClock.now(),
        )
        val inserted = Db.dbAuctionItem.insert(newItem)
        if (!inserted) {
            return CenterAuctionCreateAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        state.itemId2ItemMap[newItemId] = newItem
        return CenterAuctionCreateAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setItem(newItem.toProto())
            .build()
    }

    /*
     功能：在 AuctionActor 邮箱内校验商品归属、删除数据库记录并通知 Game 退回卖家积分。
     */
    suspend fun handleAuctionCancel(
        actor: Actor<AuctionActorId, AuctionActorState>,
        ask: CenterAuctionCancelAsk,
    ): CenterAuctionCancelAnswer {
        val state = ensureInitialized(actor)
        val existingItem = state.itemId2ItemMap[ask.itemId]
            ?: return CenterAuctionCancelAnswer.newBuilder().setCode(ErrorCode.AuctionItemNotFound).build()

        if (existingItem.sellerPlayerId != ask.playerId) {
            return CenterAuctionCancelAnswer.newBuilder().setCode(ErrorCode.AuctionNotOwner).build()
        }

        val deleted = Db.dbAuctionItem.delete(existingItem._id)
        if (!deleted) {
            state.itemId2ItemMap.remove(existingItem._id)
            return CenterAuctionCancelAnswer.newBuilder().setCode(ErrorCode.AuctionItemNotFound).build()
        }
        state.itemId2ItemMap.remove(existingItem._id)
        return CenterAuctionCancelAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setItemId(existingItem._id)
            .setRefundedScore(existingItem.score)
            .build()
    }

    /*
     功能：在 AuctionActor 邮箱内串行校验并原子成交商品、写入公共成交记录并登记结算占用。
     */
    suspend fun handleAuctionBuy(
        actor: Actor<AuctionActorId, AuctionActorState>,
        ask: CenterAuctionBuyAsk,
    ): CenterAuctionBuyAnswer {
        val state = ensureInitialized(actor)
        val targetItem = state.itemId2ItemMap[ask.itemId]
            ?: return CenterAuctionBuyAnswer.newBuilder().setCode(ErrorCode.AuctionItemNotFound).build()

        if (targetItem.sellerPlayerId == ask.buyerPlayerId) {
            return CenterAuctionBuyAnswer.newBuilder().setCode(ErrorCode.AuctionBuySelf).build()
        }
        if (targetItem.score != ask.expectedScore) {
            return CenterAuctionBuyAnswer.newBuilder().setCode(ErrorCode.AuctionPriceMismatch).build()
        }

        val deleted = Db.dbAuctionItem.delete(targetItem._id)
        if (!deleted) {
            state.itemId2ItemMap.remove(targetItem._id)
            return CenterAuctionBuyAnswer.newBuilder().setCode(ErrorCode.AuctionItemNotFound).build()
        }

        val recordId = idService.newAuctionRecordId()
        val soldRecord = DbAuctionRecord(
            _id = recordId,
            itemId = targetItem._id,
            sellerPlayerId = targetItem.sellerPlayerId,
            sellerNickname = targetItem.sellerNickname,
            buyerPlayerId = ask.buyerPlayerId,
            buyerNickname = ask.buyerNickname,
            score = targetItem.score,
            beans = targetItem.score.toLong(),
            sellerSettled = false,
            soldAt = GameClock.now(),
        )
        Db.dbAuctionRecord.insert(soldRecord)

        state.itemId2ItemMap.remove(targetItem._id)
        state.recentRecordList.addFirst(soldRecord)
        val cacheLimit = maxOf(AuctionConfigModule.recordLimit, 100)
        while (state.recentRecordList.size > cacheLimit) {
            state.recentRecordList.removeLast()
        }
        // 先标记结算占用，避免并发登录瞬间同时领取该条刚成交的记录。
        state.settlingRecordIdSet.add(recordId)

        return CenterAuctionBuyAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRecord(soldRecord.toProto())
            .build()
    }

    /*
     功能：在 AuctionActor 邮箱内查询并锁定该玩家尚未结算的离线售出记录，返回给 Game 自动入账。
     */
    suspend fun handleAuctionClaimPending(
        actor: Actor<AuctionActorId, AuctionActorState>,
        ask: CenterAuctionClaimPendingAsk,
    ): CenterAuctionClaimPendingAnswer {
        val state = ensureInitialized(actor)
        val unsettledFilter = Filters.and(
            Filters.eq("sellerPlayerId", ask.playerId),
            Filters.eq("sellerSettled", false),
        )
        val unsettledRecords = Db.dbAuctionRecord.findMany(unsettledFilter)
            .filter { it._id !in state.settlingRecordIdSet }
            .sortedWith(compareBy<DbAuctionRecord> { it.soldAt.toEpochMilliseconds() }.thenBy { it._id })

        val answerBuilder = CenterAuctionClaimPendingAnswer.newBuilder()
        for (record in unsettledRecords) {
            state.settlingRecordIdSet.add(record._id)
            answerBuilder.addRecords(record.toProto())
        }
        return answerBuilder.build()
    }

    /*
     功能：在 AuctionActor 邮箱内确认登录待结收益入账结果，成功标为已结并释放占用。
     */
    suspend fun handleAuctionConfirmPending(
        actor: Actor<AuctionActorId, AuctionActorState>,
        ask: CenterAuctionConfirmPendingAsk,
    ): CenterAuctionConfirmPendingAnswer {
        val state = ensureInitialized(actor)
        finishPayoutRecords(state, ask.recordIdsList, ask.settled)
        return CenterAuctionConfirmPendingAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 AuctionActor 邮箱内回写在线卖家收益派发结果并释放结算占用。
     */
    suspend fun handleAuctionFinishPayout(
        actor: Actor<AuctionActorId, AuctionActorState>,
        ask: AuctionFinishPayoutAsk,
    ): ActorAnswer {
        val state = ensureInitialized(actor)
        finishPayoutRecords(state, ask.recordIdsList, ask.settled)
        return ActorAnswer.newBuilder().setOk(true).build()
    }

    private suspend fun finishPayoutRecords(
        state: AuctionActorState,
        recordIds: List<Long>,
        settled: Boolean,
    ) {
        if (recordIds.isEmpty()) {
            return
        }
        if (settled) {
            Db.dbAuctionRecord.updateFieldByIds(recordIds, DbAuctionRecord::sellerSettled, true)
            val settledIdSet = recordIds.toHashSet()
            for (index in state.recentRecordList.indices) {
                val cachedRecord = state.recentRecordList[index]
                if (cachedRecord._id in settledIdSet && !cachedRecord.sellerSettled) {
                    state.recentRecordList[index] = cachedRecord.copy(sellerSettled = true)
                }
            }
        }
        state.settlingRecordIdSet.removeAll(recordIds.toSet())
    }

    private fun dispatchSellerPayoutAsync(sellerGameNodeId: NodeId, soldRecord: AuctionRecord) {
        payoutCoroutineScope.launch {
            var settledOk = false
            try {
                val payoutAsk = GameAuctionSellerPayoutAsk.newBuilder()
                    .setSellerPlayerId(soldRecord.sellerPlayerId)
                    .setRecord(soldRecord)
                    .build()
                val payoutAnswer = Cluster.callGame(sellerGameNodeId) { stub ->
                    stub.notifyAuctionSellerPayout(payoutAsk)
                }
                settledOk = payoutAnswer?.ok == true
            } catch (ex: Exception) {
                logger.warn(ex) {
                    "派发在线卖家拍卖收益失败，保留离线登录补偿: recordId=${soldRecord.recordId}, sellerId=${soldRecord.sellerPlayerId}"
                }
            } finally {
                postAuctionActorFinishPayout(listOf(soldRecord.recordId), settled = settledOk)
            }
        }
    }

    private suspend fun ensureInitialized(actor: Actor<AuctionActorId, AuctionActorState>): AuctionActorState {
        if (!actor.hasState()) {
            actor.state = AuctionActorState()
        }
        val state = actor.state
        if (state.initialized) {
            return state
        }
        val activeItems = Db.dbAuctionItem.findAll()
        state.itemId2ItemMap.clear()
        for (item in activeItems) {
            state.itemId2ItemMap[item._id] = item
        }
        val recentRecords = loadRecentRecordsFromDatabase(maxOf(AuctionConfigModule.recordLimit, 100))
        state.recentRecordList.clear()
        state.recentRecordList.addAll(recentRecords)
        state.initialized = true
        logger.info {
            "AuctionActor 初始化完成: activeItems=${state.itemId2ItemMap.size}, recentRecords=${state.recentRecordList.size}"
        }
        return state
    }

    private suspend fun loadRecentRecordsFromDatabase(limit: Int): List<DbAuctionRecord> {
        return Db.dbAuctionRecord.findSortedLimit(
            filter = Filters.empty(),
            sort = Sorts.descending("soldAt", "_id"),
            limit = limit,
        )
    }
}
