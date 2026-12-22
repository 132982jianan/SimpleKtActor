package game.center.modules.auction.manager

import game.center.modules.auction.actor.AuctionActor
import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import game.center.modules.auction.actor.AuctionActorId
import game.center.modules.auction.actor.AuctionActorState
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
import game.rpc.proto.AuctionFinishPayoutAnswer
import game.rpc.proto.AuctionFinishPayoutAsk
import game.rpc.proto.AuctionInitAnswer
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
        actorManagerService.callProto<AuctionActorId, AuctionInitAsk, AuctionInitAnswer>(
            AuctionActorId,
            AuctionInitAsk.getDefaultInstance(),
        )
    }

    /*
     功能：调用 AuctionActor 查询拍卖市场、我的挂单与公共成交记录。
     */
    suspend fun callAuctionActorList(centerAuctionListAsk: CenterAuctionListAsk): CenterAuctionListAnswer {
        return actorManagerService.callProto(AuctionActorId, centerAuctionListAsk)
            ?: CenterAuctionListAnswer.newBuilder()
                .setResponse(AuctionListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
                .build()
    }

    /*
     功能：调用 AuctionActor 校验单人挂单上限并登记新上架商品。
     */
    suspend fun callAuctionActorCreate(centerAuctionCreateAsk: CenterAuctionCreateAsk): CenterAuctionCreateAnswer {
        return actorManagerService.callProto(AuctionActorId, centerAuctionCreateAsk)
            ?: CenterAuctionCreateAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：调用 AuctionActor 校验归属并下架指定在售商品。
     */
    suspend fun callAuctionActorCancel(centerAuctionCancelAsk: CenterAuctionCancelAsk): CenterAuctionCancelAnswer {
        return actorManagerService.callProto(AuctionActorId, centerAuctionCancelAsk)
            ?: CenterAuctionCancelAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：调用 AuctionActor 原子完成商品成交，并在成交后异步向在线卖家派发豆子收益。
     */
    suspend fun callAuctionActorBuy(centerAuctionBuyAsk: CenterAuctionBuyAsk): CenterAuctionBuyAnswer {
        // 1. 投递购买请求给 AuctionActor 执行串行原子成交
        val centerAuctionBuyAnswer = actorManagerService.callProto<AuctionActorId, CenterAuctionBuyAsk, CenterAuctionBuyAnswer>(
            AuctionActorId,
            centerAuctionBuyAsk,
        ) ?: return CenterAuctionBuyAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()

        // 2. 成交成功后向在线卖家异步派发收益，离线则释放占用等待登录补偿
        if (centerAuctionBuyAnswer.code == ErrorCode.ErrOk && centerAuctionBuyAnswer.hasRecord()) {
            val soldRecord = centerAuctionBuyAnswer.record
            val sellerGameNodeId = centerPlayerService.getOnlineGameNodeId(soldRecord.sellerPlayerId)
            if (sellerGameNodeId != null) {
                dispatchSellerPayoutAsync(sellerGameNodeId, soldRecord)
            } else {
                // 卖家离线，释放结算占用标记，等待卖家下次登录自动结算。
                postAuctionActorFinishPayout(listOf(soldRecord.recordId), settled = false)
            }
        }
        return centerAuctionBuyAnswer
    }

    /*
     功能：玩家上线时向 AuctionActor 认领该玩家离线期间尚未入账的售出成交记录。
     */
    suspend fun callAuctionActorClaimPending(
        centerAuctionClaimPendingAsk: CenterAuctionClaimPendingAsk,
    ): CenterAuctionClaimPendingAnswer {
        return actorManagerService.callProto(AuctionActorId, centerAuctionClaimPendingAsk)
            ?: CenterAuctionClaimPendingAnswer.getDefaultInstance()
    }

    /*
     功能：接收 Game 对待结收益入账结果的确认，通知 AuctionActor 落库标已结或释放占用。
     */
    suspend fun callAuctionActorConfirmPending(
        centerAuctionConfirmPendingAsk: CenterAuctionConfirmPendingAsk,
    ): CenterAuctionConfirmPendingAnswer {
        return actorManagerService.callProto(AuctionActorId, centerAuctionConfirmPendingAsk)
            ?: CenterAuctionConfirmPendingAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：异步向 AuctionActor 投递卖家收益派发完成通知。
     */
    fun postAuctionActorFinishPayout(recordIds: List<Long>, settled: Boolean) {
        if (recordIds.isEmpty()) {
            return
        }
        val auctionFinishPayoutAsk = AuctionFinishPayoutAsk.newBuilder()
            .addAllRecordIds(recordIds)
            .setSettled(settled)
            .build()
        actorManagerService.postProto(AuctionActorId, auctionFinishPayoutAsk)
    }

    /*
     功能：确保 AuctionActor 状态已初始化并从 MongoDB 恢复在售商品与最近公共成交记录。
     */
    private suspend fun ensureLoaded(auctionActor: AuctionActor): AuctionActorState {
        // 1. 懒初始化 Actor 内存状态对象
        if (!auctionActor.hasState()) {
            auctionActor.state = AuctionActorState()
        }
        val auctionActorState = auctionActor.state
        // 2. 首次加载时从 MongoDB 恢复全部在售商品与最近公共成交记录
        if (!auctionActorState.initialized) {
            val activeItems = Db.dbAuctionItem.findAll()
            auctionActorState.itemId2ItemMap.clear()
            for (item in activeItems) {
                auctionActorState.itemId2ItemMap[item._id] = item
            }
            val recentRecords = loadRecentRecordsFromDatabase(maxOf(AuctionConfigModule.recordLimit, 100))
            auctionActorState.recentRecordList.clear()
            auctionActorState.recentRecordList.addAll(recentRecords)
            auctionActorState.initialized = true
            logger.info {
                "AuctionActor 初始化完成: activeItems=${auctionActorState.itemId2ItemMap.size}, recentRecords=${auctionActorState.recentRecordList.size}"
            }
        }
        return auctionActorState
    }

    /*
     功能：在 AuctionActor 邮箱内从 MongoDB 恢复全部在售商品与最近公共成交记录。
     */
    suspend fun handleAuctionInit(auctionActor: AuctionActor): AuctionInitAnswer {
        ensureLoaded(auctionActor)
        return AuctionInitAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 AuctionActor 邮箱内查询并排序拍卖市场列表、我的挂单与公共成交记录。
     */
    suspend fun handleAuctionList(
        auctionActor: AuctionActor,
        centerAuctionListAsk: CenterAuctionListAsk,
    ): CenterAuctionListAnswer {
        // 1. 确保内存缓存已加载并按请求类型排序在售商品列表
        val auctionActorState = ensureLoaded(auctionActor)
        val sortType = centerAuctionListAsk.request.sortType
        val sortedMarketItems = when (sortType) {
            AuctionSortType.AuctionSortScoreAsc -> auctionActorState.itemId2ItemMap.values.sortedWith(
                compareBy<DbAuctionItem> { it.score }
                    .thenByDescending { it.createdAt.toEpochMilliseconds() }
                    .thenByDescending { it._id },
            )
            AuctionSortType.AuctionSortScoreDesc -> auctionActorState.itemId2ItemMap.values.sortedWith(
                compareByDescending<DbAuctionItem> { it.score }
                    .thenByDescending { it.createdAt.toEpochMilliseconds() }
                    .thenByDescending { it._id },
            )
            else -> auctionActorState.itemId2ItemMap.values.sortedWith(
                compareByDescending<DbAuctionItem> { it.createdAt.toEpochMilliseconds() }
                    .thenByDescending { it._id },
            )
        }

        // 2. 筛选当前玩家自己的在售挂单并按时间倒序排列
        val myActiveItems = auctionActorState.itemId2ItemMap.values
            .filter { it.sellerPlayerId == centerAuctionListAsk.playerId }
            .sortedWith(
                compareByDescending<DbAuctionItem> { it.createdAt.toEpochMilliseconds() }
                    .thenByDescending { it._id },
            )

        // 3. 补齐并截取指定条数的最近公共成交记录
        val recordLimit = AuctionConfigModule.recordLimit
        if (auctionActorState.recentRecordList.size < recordLimit) {
            val loadedRecords = loadRecentRecordsFromDatabase(recordLimit)
            auctionActorState.recentRecordList.clear()
            auctionActorState.recentRecordList.addAll(loadedRecords)
        }
        val visibleRecords = auctionActorState.recentRecordList.take(recordLimit)

        // 4. 组装市场商品、我的挂单与公共成交记录协议响应
        val auctionListRespBuilder = AuctionListResp.newBuilder().setCode(ErrorCode.ErrOk)
        for (item in sortedMarketItems) {
            auctionListRespBuilder.addItems(item.toProto())
        }
        for (myItem in myActiveItems) {
            auctionListRespBuilder.addMyItems(myItem.toProto())
        }
        for (record in visibleRecords) {
            auctionListRespBuilder.addRecords(record.toProto())
        }
        return CenterAuctionListAnswer.newBuilder().setResponse(auctionListRespBuilder.build()).build()
    }

    /*
     功能：在 AuctionActor 邮箱内校验单人同时挂单上限并持久化新上架商品。
     */
    suspend fun handleAuctionCreate(
        auctionActor: AuctionActor,
        centerAuctionCreateAsk: CenterAuctionCreateAsk,
    ): CenterAuctionCreateAnswer {
        // 1. 校验积分挂单范围与单人最大挂单数量限制
        val auctionActorState = ensureLoaded(auctionActor)
        val minScore = AuctionConfigModule.minScore
        val maxScore = AuctionConfigModule.maxScore
        if (centerAuctionCreateAsk.score !in minScore..maxScore) {
            return CenterAuctionCreateAnswer.newBuilder().setCode(ErrorCode.AuctionScoreOutOfRange).build()
        }

        val currentListingCount = auctionActorState.itemId2ItemMap.values.count { it.sellerPlayerId == centerAuctionCreateAsk.playerId }
        if (currentListingCount >= AuctionConfigModule.maxListingsPerPlayer) {
            return CenterAuctionCreateAnswer.newBuilder().setCode(ErrorCode.AuctionListingLimitReached).build()
        }

        // 2. 生成商品 ID 并持久化到 MongoDB
        val newItemId = idService.newAuctionItemId()
        val newItem = DbAuctionItem(
            _id = newItemId,
            sellerPlayerId = centerAuctionCreateAsk.playerId,
            sellerNickname = centerAuctionCreateAsk.nickname,
            score = centerAuctionCreateAsk.score,
            createdAt = GameClock.now(),
        )
        val inserted = Db.dbAuctionItem.insert(newItem)
        if (!inserted) {
            return CenterAuctionCreateAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        // 3. 更新内存索引并返回新上架商品信息
        auctionActorState.itemId2ItemMap[newItemId] = newItem
        return CenterAuctionCreateAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setItem(newItem.toProto())
            .build()
    }

    /*
     功能：在 AuctionActor 邮箱内校验商品归属、删除数据库记录并通知 Game 退回卖家积分。
     */
    suspend fun handleAuctionCancel(
        auctionActor: AuctionActor,
        centerAuctionCancelAsk: CenterAuctionCancelAsk,
    ): CenterAuctionCancelAnswer {
        // 1. 校验目标商品存在性与卖家归属权限
        val auctionActorState = ensureLoaded(auctionActor)
        val existingItem = auctionActorState.itemId2ItemMap[centerAuctionCancelAsk.itemId]
            ?: return CenterAuctionCancelAnswer.newBuilder().setCode(ErrorCode.AuctionItemNotFound).build()

        if (existingItem.sellerPlayerId != centerAuctionCancelAsk.playerId) {
            return CenterAuctionCancelAnswer.newBuilder().setCode(ErrorCode.AuctionNotOwner).build()
        }

        // 2. 从数据库与内存缓存中移除商品并返回需退还的积分
        val deleted = Db.dbAuctionItem.delete(existingItem._id)
        if (!deleted) {
            auctionActorState.itemId2ItemMap.remove(existingItem._id)
            return CenterAuctionCancelAnswer.newBuilder().setCode(ErrorCode.AuctionItemNotFound).build()
        }
        auctionActorState.itemId2ItemMap.remove(existingItem._id)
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
        auctionActor: AuctionActor,
        centerAuctionBuyAsk: CenterAuctionBuyAsk,
    ): CenterAuctionBuyAnswer {
        // 1. 校验商品存在、禁止自买且核对报价一致
        val auctionActorState = ensureLoaded(auctionActor)
        val targetItem = auctionActorState.itemId2ItemMap[centerAuctionBuyAsk.itemId]
            ?: return CenterAuctionBuyAnswer.newBuilder().setCode(ErrorCode.AuctionItemNotFound).build()

        if (targetItem.sellerPlayerId == centerAuctionBuyAsk.buyerPlayerId) {
            return CenterAuctionBuyAnswer.newBuilder().setCode(ErrorCode.AuctionBuySelf).build()
        }
        if (targetItem.score != centerAuctionBuyAsk.expectedScore) {
            return CenterAuctionBuyAnswer.newBuilder().setCode(ErrorCode.AuctionPriceMismatch).build()
        }

        // 2. 删除在售记录，确保成交原子性
        val deleted = Db.dbAuctionItem.delete(targetItem._id)
        if (!deleted) {
            auctionActorState.itemId2ItemMap.remove(targetItem._id)
            return CenterAuctionBuyAnswer.newBuilder().setCode(ErrorCode.AuctionItemNotFound).build()
        }

        // 3. 生成成交记录并落库
        val recordId = idService.newAuctionRecordId()
        val soldRecord = DbAuctionRecord(
            _id = recordId,
            itemId = targetItem._id,
            sellerPlayerId = targetItem.sellerPlayerId,
            sellerNickname = targetItem.sellerNickname,
            buyerPlayerId = centerAuctionBuyAsk.buyerPlayerId,
            buyerNickname = centerAuctionBuyAsk.buyerNickname,
            score = targetItem.score,
            beans = targetItem.score.toLong(),
            sellerSettled = false,
            soldAt = GameClock.now(),
        )
        Db.dbAuctionRecord.insert(soldRecord)

        // 4. 更新内存商品索引、最近成交缓存并登记卖家结算占用标记
        auctionActorState.itemId2ItemMap.remove(targetItem._id)
        auctionActorState.recentRecordList.addFirst(soldRecord)
        val cacheLimit = maxOf(AuctionConfigModule.recordLimit, 100)
        while (auctionActorState.recentRecordList.size > cacheLimit) {
            auctionActorState.recentRecordList.removeLast()
        }
        // 先标记结算占用，避免并发登录瞬间同时领取该条刚成交的记录。
        auctionActorState.settlingRecordIdSet.add(recordId)

        return CenterAuctionBuyAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRecord(soldRecord.toProto())
            .build()
    }

    /*
     功能：在 AuctionActor 邮箱内查询并锁定该玩家尚未结算的离线售出记录，返回给 Game 自动入账。
     */
    suspend fun handleAuctionClaimPending(
        auctionActor: AuctionActor,
        centerAuctionClaimPendingAsk: CenterAuctionClaimPendingAsk,
    ): CenterAuctionClaimPendingAnswer {
        // 1. 查询该卖家未结算且未被占用锁定的历史成交记录
        val auctionActorState = ensureLoaded(auctionActor)
        val unsettledFilter = Filters.and(
            Filters.eq("sellerPlayerId", centerAuctionClaimPendingAsk.playerId),
            Filters.eq("sellerSettled", false),
        )
        val unsettledRecords = Db.dbAuctionRecord.findMany(unsettledFilter)
            .filter { it._id !in auctionActorState.settlingRecordIdSet }
            .sortedWith(compareBy<DbAuctionRecord> { it.soldAt.toEpochMilliseconds() }.thenBy { it._id })

        // 2. 批量标记结算中占用并返回待入账记录列表
        val answerBuilder = CenterAuctionClaimPendingAnswer.newBuilder()
        for (record in unsettledRecords) {
            auctionActorState.settlingRecordIdSet.add(record._id)
            answerBuilder.addRecords(record.toProto())
        }
        return answerBuilder.build()
    }

    /*
     功能：在 AuctionActor 邮箱内确认登录待结收益入账结果，成功标为已结并释放占用。
     */
    suspend fun handleAuctionConfirmPending(
        auctionActor: AuctionActor,
        centerAuctionConfirmPendingAsk: CenterAuctionConfirmPendingAsk,
    ): CenterAuctionConfirmPendingAnswer {
        finishPayoutRecords(ensureLoaded(auctionActor), centerAuctionConfirmPendingAsk.recordIdsList, centerAuctionConfirmPendingAsk.settled)
        return CenterAuctionConfirmPendingAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 AuctionActor 邮箱内回写在线卖家收益派发结果并释放结算占用。
     */
    suspend fun handleAuctionFinishPayout(
        auctionActor: AuctionActor,
        auctionFinishPayoutAsk: AuctionFinishPayoutAsk,
    ): AuctionFinishPayoutAnswer {
        finishPayoutRecords(ensureLoaded(auctionActor), auctionFinishPayoutAsk.recordIdsList, auctionFinishPayoutAsk.settled)
        return AuctionFinishPayoutAnswer.newBuilder().setOk(true).build()
    }

    private suspend fun finishPayoutRecords(
        auctionActorState: AuctionActorState,
        recordIds: List<Long>,
        settled: Boolean,
    ) {
        // 1. 过滤空列表，若入账成功则批量回写数据库与最近成交缓存
        if (recordIds.isEmpty()) {
            return
        }
        if (settled) {
            Db.dbAuctionRecord.updateFieldByIds(recordIds, DbAuctionRecord::sellerSettled, true)
            val settledIdSet = recordIds.toHashSet()
            for (index in auctionActorState.recentRecordList.indices) {
                val cachedRecord = auctionActorState.recentRecordList[index]
                if (cachedRecord._id in settledIdSet && !cachedRecord.sellerSettled) {
                    auctionActorState.recentRecordList[index] = cachedRecord.copy(sellerSettled = true)
                }
            }
        }
        // 2. 释放对应记录的结算占用标记
        auctionActorState.settlingRecordIdSet.removeAll(recordIds.toSet())
    }

    private fun dispatchSellerPayoutAsync(sellerGameNodeId: NodeId, soldRecord: AuctionRecord) {
        payoutCoroutineScope.launch {
            var settledOk = false
            try {
                // 1. 异步调用卖家所在 Game 节点实时发放拍卖豆子收益
                val gameAuctionSellerPayoutAsk = GameAuctionSellerPayoutAsk.newBuilder()
                    .setSellerPlayerId(soldRecord.sellerPlayerId)
                    .setRecord(soldRecord)
                    .build()
                val gameAuctionSellerPayoutAnswer = Cluster.callGame(sellerGameNodeId) { stub ->
                    stub.notifyAuctionSellerPayout(gameAuctionSellerPayoutAsk)
                }
                settledOk = gameAuctionSellerPayoutAnswer?.ok == true
            } catch (exception: Exception) {
                logger.warn(exception) {
                    "派发在线卖家拍卖收益失败，保留离线登录补偿: recordId=${soldRecord.recordId}, sellerId=${soldRecord.sellerPlayerId}"
                }
            } finally {
                // 2. 无论成功或失败均回调 AuctionActor 确认落库或释放占用
                postAuctionActorFinishPayout(listOf(soldRecord.recordId), settled = settledOk)
            }
        }
    }

    private suspend fun loadRecentRecordsFromDatabase(limit: Int): List<DbAuctionRecord> {
        return Db.dbAuctionRecord.findSortedLimit(
            filter = Filters.empty(),
            sort = Sorts.descending("soldAt", "_id"),
            limit = limit,
        )
    }
}
