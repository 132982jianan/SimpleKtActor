package game.center.modules.mail.manager

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import game.center.modules.mail.actor.MailActor
import game.center.modules.mail.actor.MailActorState
import game.center.modules.player.CenterPlayerService
import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.db.DbMail
import game.common.db.model.MailRewardEntry
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.modules.id.IdService
import game.common.modules.mail.config.MailConfigModule
import game.common.mongo.Db
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ErrorCode
import game.proto.MailClaimReq
import game.proto.MailClaimResp
import game.proto.MailDeletePush
import game.proto.MailDeleteReq
import game.proto.MailDeleteResp
import game.proto.MailInfo
import game.proto.MailListResp
import game.proto.MailLockReq
import game.proto.MailLockResp
import game.proto.MailMarkReq
import game.proto.MailMarkResp
import game.proto.MailReadReq
import game.proto.MailReadResp
import game.proto.MailRewardItem
import game.proto.MailUpdatePush
import game.rpc.proto.CenterMailListAnswer
import game.rpc.proto.CenterMailSummaryAnswer
import game.rpc.proto.MailActorDeliverAnswer
import game.rpc.proto.MailActorDeliverAsk
import game.rpc.proto.MailActorIdleCheckAsk
import game.rpc.proto.MailActorListWithGlobalsAnswer
import game.rpc.proto.MailActorListWithGlobalsAsk
import game.rpc.proto.MailActorSummaryWithGlobalsAnswer
import game.rpc.proto.MailActorSummaryWithGlobalsAsk
import game.rpc.proto.MailActorSyncGlobalTemplate
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 功能：单玩家个人收件箱 MailActor 业务管理器，负责懒加载、全服邮件合并、100 封上限淘汰、读/锁/藏/领/删与空闲卸载。
 */
object MailPlayerBoxManager : IService {
    private const val IDLE_UNLOAD_MILLIS = 10 * 60 * 1000L

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val mailProtoManager: MailProtoManager
        get() = SingletonFactory.getInst(MailProtoManager::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：确保 MailActor 状态已初始化并从 MongoDB 懒加载未过期个人邮件，同时刷新空闲卸载计时。
     */
    private suspend fun ensureLoaded(actor: MailActor): MailActorState {
        // 1. 懒初始化个人邮箱状态并注册关闭时取消空闲定时器的钩子
        val playerId = actor.actorId.playerId
        if (!actor.hasState()) {
            val state = MailActorState(playerId = playerId)
            actor.state = state
            actor.onClose {
                state.idleTimerJob?.cancel()
                state.idleTimerJob = null
            }
        }
        // 2. 首次访问时从 MongoDB 加载未过期个人邮件并刷新活跃心跳
        val state = actor.state
        if (!state.loaded) {
            val loadedList = Db.dbMail.findMany(
                Filters.eq(DbMail::playerId.name, playerId),
            )
            val nowMillis = GameClock.nowMillis()
            state.mailId2DocMap.clear()
            for (mailDoc in loadedList) {
                if (mailDoc.expireAt.toEpochMilliseconds() > nowMillis) {
                    state.mailId2DocMap[mailDoc._id] = mailDoc
                }
            }
            state.loaded = true
        }
        touchActive(actor)
        return state
    }

    /*
     功能：处理 MailActor 空闲超时检查，若超过 10 分钟无新请求则关闭 Actor 释放内存。
     */
    fun handleIdleCheck(actor: MailActor, ask: MailActorIdleCheckAsk) {
        if (!actor.hasState()) {
            actor.close()
            return
        }
        val state = actor.state
        if (state.lastActiveAtMs <= ask.lastActiveAtMs) {
            state.idleTimerJob?.cancel()
            state.idleTimerJob = null
            actor.close()
        }
    }

    /*
     功能：按指定逻辑时间戳从内存收件箱剔除已过期邮件。
     */
    fun handleEvictExpired(actor: MailActor, cutoffMillis: Long) {
        // 1. 筛选并从内存邮箱中移除已到期的邮件记录
        if (!actor.hasState()) {
            return
        }
        val state = actor.state
        val expiredMailIds = state.mailId2DocMap.values
            .filter { it.expireAt.toEpochMilliseconds() <= cutoffMillis }
            .map { it._id }
        if (expiredMailIds.isEmpty()) {
            return
        }
        for (mailId in expiredMailIds) {
            state.mailId2DocMap.remove(mailId)
        }
        // 2. 重新计算红点摘要并向在线玩家推送删除同步包
        val summary = mailProtoManager.toMailSummaryPush(state.mailId2DocMap.values)
        centerPlayerService.postGamePushToPlayer(
            state.playerId,
            MailDeletePush.newBuilder()
                .addAllDeletedMailIds(expiredMailIds)
                .setUnreadCount(summary.unreadCount)
                .setUnclaimedCount(summary.unclaimedCount)
                .build(),
        )
    }

    /*
     功能：向个人收件箱投递 1 封新邮件，落盘后执行 100 封上限淘汰并向在线玩家实时推送红点。
     */
    suspend fun handleDeliverMail(actor: MailActor, ask: MailActorDeliverAsk): MailActorDeliverAnswer {
        // 1. 加载邮箱并清理过期缓存，构造新邮件文档落库并写入内存
        val state = ensureLoaded(actor)
        purgeExpiredInMemory(state, GameClock.nowMillis())
        val mailId = idService.newMailId()
        val rewardList = ask.rewardsList.map { MailRewardEntry.fromProto(it) }
        val dbMail = DbMail(
            _id = mailId,
            playerId = state.playerId,
            globalMailId = ask.globalMailId,
            templateKey = ask.templateKey,
            title = ask.title,
            content = ask.content,
            flag = ask.flag,
            rewards = rewardList,
            mailCategory = ask.mailCategory,
            extraJson = ask.extraJson,
            createdAt = Instant.fromEpochMilliseconds(ask.createdAtMs),
            expireAt = Instant.fromEpochMilliseconds(ask.expireAtMs),
        )
        Db.dbMail.insert(dbMail)
        state.mailId2DocMap[mailId] = dbMail

        // 2. 执行邮箱容量上限淘汰策略并计算最新红点计数
        val evictedIds = enforceInboxLimit(state)
        val summary = mailProtoManager.toMailSummaryPush(state.mailId2DocMap.values)
        // 3. 向在线玩家推送新邮件通知与超容淘汰删除通知
        centerPlayerService.postGamePushToPlayer(
            state.playerId,
            MailUpdatePush.newBuilder()
                .setMail(mailProtoManager.toMailInfo(dbMail))
                .setUnreadCount(summary.unreadCount)
                .setUnclaimedCount(summary.unclaimedCount)
                .build(),
        )
        if (evictedIds.isNotEmpty()) {
            centerPlayerService.postGamePushToPlayer(
                state.playerId,
                MailDeletePush.newBuilder()
                    .addAllDeletedMailIds(evictedIds)
                    .setUnreadCount(summary.unreadCount)
                    .setUnclaimedCount(summary.unclaimedCount)
                    .build(),
            )
        }
        return MailActorDeliverAnswer.newBuilder()
            .setOk(true)
            .setMailId(mailId)
            .build()
    }

    /*
     功能：合并新增全服邮件模板后返回个人完整邮件列表（按创建时间倒序）。
     */
    suspend fun handleListWithGlobals(
        actor: MailActor,
        ask: MailActorListWithGlobalsAsk,
    ): MailActorListWithGlobalsAnswer {
        // 1. 加载邮箱、剔除内存过期项并合并增量全服邮件模板
        val state = ensureLoaded(actor)
        val nowMillis = GameClock.nowMillis()
        purgeExpiredInMemory(state, nowMillis)
        mergeGlobalMails(state, ask.newGlobalMailsList)

        // 2. 按创建时间倒序排列并组装完整收件箱列表与推进后的全服游标
        val sortedDocs = state.mailId2DocMap.values.sortedWith(
            compareByDescending<DbMail> { it.createdAt.toEpochMilliseconds() }.thenByDescending { it._id },
        )
        val summary = mailProtoManager.toMailSummaryPush(sortedDocs)
        val respBuilder = MailListResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setUnreadCount(summary.unreadCount)
            .setUnclaimedCount(summary.unclaimedCount)
            .setMaxInboxCount(MailConfigModule.maxInboxCount)
        for (doc in sortedDocs) {
            respBuilder.addMails(mailProtoManager.toMailInfo(doc))
        }
        val newCursor = maxOf(ask.lastPulledGlobalMailId, ask.latestGlobalMailId)
        return MailActorListWithGlobalsAnswer.newBuilder()
            .setResponse(respBuilder.build())
            .setNewLastPulledGlobalMailId(newCursor)
            .build()
    }

    /*
     功能：合并新增全服邮件模板后返回登录用邮箱红点摘要。
     */
    suspend fun handleSummaryWithGlobals(
        actor: MailActor,
        ask: MailActorSummaryWithGlobalsAsk,
    ): MailActorSummaryWithGlobalsAnswer {
        // 1. 加载邮箱、剔除过期项并合并增量全服邮件
        val state = ensureLoaded(actor)
        val nowMillis = GameClock.nowMillis()
        purgeExpiredInMemory(state, nowMillis)
        mergeGlobalMails(state, ask.newGlobalMailsList)

        // 2. 统计未读/待领红点摘要并推进全服邮件拉取游标
        val summary = mailProtoManager.toMailSummaryPush(state.mailId2DocMap.values)
        val newCursor = maxOf(ask.lastPulledGlobalMailId, ask.latestGlobalMailId)
        return MailActorSummaryWithGlobalsAnswer.newBuilder()
            .setSummary(summary)
            .setNewLastPulledGlobalMailId(newCursor)
            .build()
    }

    /*
     功能：将指定个人邮件标记为已读并持久化。
     */
    suspend fun handleRead(actor: MailActor, request: MailReadReq): MailReadResp {
        // 1. 校验目标邮件存在且未过期
        val state = ensureLoaded(actor)
        val nowMillis = GameClock.nowMillis()
        purgeExpiredInMemory(state, nowMillis)
        val existingDoc = state.mailId2DocMap[request.mailId]
            ?: return MailReadResp.newBuilder().setCode(ErrorCode.MailNotFound).build()
        if (existingDoc.expireAt.toEpochMilliseconds() <= nowMillis) {
            state.mailId2DocMap.remove(existingDoc._id)
            return MailReadResp.newBuilder().setCode(ErrorCode.MailExpired).build()
        }
        // 2. 若尚未已读则置位 FLAG_READ 并持久化，返回最新邮件详情
        val updatedDoc = if (existingDoc.isRead) {
            existingDoc
        } else {
            val nextDoc = existingDoc.copy(flag = existingDoc.flag or DbMail.FLAG_READ)
            Db.dbMail.replace(nextDoc)
            state.mailId2DocMap[nextDoc._id] = nextDoc
            nextDoc
        }
        return MailReadResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setMail(mailProtoManager.toMailInfo(updatedDoc))
            .build()
    }

    /*
     功能：切换指定个人邮件的锁定/解锁状态（锁定邮件免疫单删、一键删除与 100 封上限淘汰）。
     */
    suspend fun handleLock(actor: MailActor, request: MailLockReq): MailLockResp {
        // 1. 校验目标邮件存在并计算切换后的锁定标志位
        val state = ensureLoaded(actor)
        val nowMillis = GameClock.nowMillis()
        purgeExpiredInMemory(state, nowMillis)
        val existingDoc = state.mailId2DocMap[request.mailId]
            ?: return MailLockResp.newBuilder().setCode(ErrorCode.MailNotFound).build()
        val newFlag = if (request.locked) {
            existingDoc.flag or DbMail.FLAG_LOCKED
        } else {
            existingDoc.flag and DbMail.FLAG_LOCKED.inv()
        }
        // 2. 若标志位发生变化则落库并更新内存缓存，返回最新邮件信息
        val updatedDoc = if (newFlag == existingDoc.flag) {
            existingDoc
        } else {
            val nextDoc = existingDoc.copy(flag = newFlag)
            Db.dbMail.replace(nextDoc)
            state.mailId2DocMap[nextDoc._id] = nextDoc
            nextDoc
        }
        return MailLockResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setMail(mailProtoManager.toMailInfo(updatedDoc))
            .build()
    }

    /*
     功能：切换指定个人邮件的收藏星标状态。
     */
    suspend fun handleMark(actor: MailActor, request: MailMarkReq): MailMarkResp {
        // 1. 校验目标邮件存在并计算切换后的星标收藏标志位
        val state = ensureLoaded(actor)
        val nowMillis = GameClock.nowMillis()
        purgeExpiredInMemory(state, nowMillis)
        val existingDoc = state.mailId2DocMap[request.mailId]
            ?: return MailMarkResp.newBuilder().setCode(ErrorCode.MailNotFound).build()
        val newFlag = if (request.marked) {
            existingDoc.flag or DbMail.FLAG_MARKED
        } else {
            existingDoc.flag and DbMail.FLAG_MARKED.inv()
        }
        // 2. 若标志位变化则落库更新缓存并返回最新邮件详情
        val updatedDoc = if (newFlag == existingDoc.flag) {
            existingDoc
        } else {
            val nextDoc = existingDoc.copy(flag = newFlag)
            Db.dbMail.replace(nextDoc)
            state.mailId2DocMap[nextDoc._id] = nextDoc
            nextDoc
        }
        return MailMarkResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setMail(mailProtoManager.toMailInfo(updatedDoc))
            .build()
    }

    /*
     功能：两阶段无锁领奖阶段一：串行校验并标记邮件已读已领，返回待入账的合并附件列表。
     */
    suspend fun handleClaim(actor: MailActor, request: MailClaimReq): MailClaimResp {
        // 1. 加载邮箱并按单封/批量/一键领奖模式筛选可领奖的目标邮件
        val state = ensureLoaded(actor)
        val now = GameClock.now()
        val nowMillis = now.toEpochMilliseconds()
        purgeExpiredInMemory(state, nowMillis)

        val isBulk = request.mailIdsCount == 0
        val targetDocs = if (isBulk) {
            state.mailId2DocMap.values.filter { it.hasClaimableReward }
        } else {
            val requestedIds = request.mailIdsList.distinct()
            if (requestedIds.size == 1) {
                val singleId = requestedIds[0]
                val doc = state.mailId2DocMap[singleId]
                    ?: return MailClaimResp.newBuilder().setCode(ErrorCode.MailNotFound).build()
                if (doc.expireAt.toEpochMilliseconds() <= nowMillis) {
                    state.mailId2DocMap.remove(singleId)
                    return MailClaimResp.newBuilder().setCode(ErrorCode.MailExpired).build()
                }
                if (doc.rewards.isEmpty() || doc.isShowOnly) {
                    return MailClaimResp.newBuilder().setCode(ErrorCode.MailNoReward).build()
                }
                if (doc.isClaimed) {
                    return MailClaimResp.newBuilder().setCode(ErrorCode.MailAlreadyClaimed).build()
                }
                listOf(doc)
            } else {
                requestedIds.mapNotNull { state.mailId2DocMap[it] }.filter { it.hasClaimableReward }
            }
        }

        if (targetDocs.isEmpty()) {
            return MailClaimResp.newBuilder().setCode(ErrorCode.MailNoReward).build()
        }

        // 2. 逐封标记已读已领并落库，同时按道具 ID 累加合并附件数量
        val claimedMailIds = ArrayList<Long>(targetDocs.size)
        val updatedInfos = ArrayList<MailInfo>(targetDocs.size)
        val mergedItemId2CountMap = LinkedHashMap<Int, Long>()

        for (doc in targetDocs) {
            val nextDoc = doc.copy(
                flag = doc.flag or DbMail.FLAG_READ or DbMail.FLAG_CLAIMED,
                claimedAt = now,
            )
            Db.dbMail.replace(nextDoc)
            state.mailId2DocMap[nextDoc._id] = nextDoc
            claimedMailIds.add(nextDoc._id)
            updatedInfos.add(mailProtoManager.toMailInfo(nextDoc))
            for (rewardEntry in nextDoc.rewards) {
                if (rewardEntry.count <= 0L) {
                    continue
                }
                val prevCount = mergedItemId2CountMap[rewardEntry.itemId] ?: 0L
                mergedItemId2CountMap[rewardEntry.itemId] = prevCount + rewardEntry.count
            }
        }

        // 3. 构造合并后的附件奖励列表并返回给 Game 执行第二阶段入账
        val mergedRewards = mergedItemId2CountMap.entries.map { (itemId, totalCount) ->
            MailRewardItem.newBuilder()
                .setItemId(itemId)
                .setCount(totalCount)
                .build()
        }

        return MailClaimResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .addAllClaimedMailIds(claimedMailIds)
            .addAllUpdatedMails(updatedInfos)
            .addAllRewards(mergedRewards)
            .build()
    }

    /*
     功能：单删或一键删除已读已领且未锁定的邮件，绝对保护已锁定与未领附件邮件。
     */
    suspend fun handleDelete(actor: MailActor, request: MailDeleteReq): MailDeleteResp {
        // 1. 加载邮箱并按单删/批量/一键清理模式筛选安全可删邮件（保护锁定与未领附件）
        val state = ensureLoaded(actor)
        val nowMillis = GameClock.nowMillis()
        purgeExpiredInMemory(state, nowMillis)

        val isBulk = request.mailIdsCount == 0
        val deletableIds = if (isBulk) {
            state.mailId2DocMap.values
                .filter { !it.isLocked && it.isRead && !it.hasClaimableReward }
                .map { it._id }
        } else {
            val requestedIds = request.mailIdsList.distinct()
            if (requestedIds.size == 1) {
                val singleId = requestedIds[0]
                val doc = state.mailId2DocMap[singleId]
                    ?: return MailDeleteResp.newBuilder().setCode(ErrorCode.MailNotFound).build()
                if (doc.isLocked) {
                    return MailDeleteResp.newBuilder().setCode(ErrorCode.MailLockedCannotDelete).build()
                }
                if (doc.hasClaimableReward) {
                    return MailDeleteResp.newBuilder().setCode(ErrorCode.MailUnclaimedCannotDelete).build()
                }
                listOf(singleId)
            } else {
                requestedIds.mapNotNull { state.mailId2DocMap[it] }
                    .filter { !it.isLocked && !it.hasClaimableReward }
                    .map { it._id }
            }
        }

        // 2. 从数据库与内存缓存批量删除已选邮件并返回删除 ID 列表
        if (deletableIds.isNotEmpty()) {
            Db.dbMail.deleteMany(Filters.`in`("_id", deletableIds))
            for (mailId in deletableIds) {
                state.mailId2DocMap.remove(mailId)
            }
        }

        return MailDeleteResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .addAllDeletedMailIds(deletableIds)
            .build()
    }

    /*
     功能：执行纯函数版 100 封容量上限淘汰策略（按 3 级优先级选择淘汰 ID，已锁定邮件永不淘汰）。
     */
    fun selectEvictionMailIds(mailCollection: Collection<DbMail>, maxInboxCount: Int): List<Long> {
        // 1. 计算超出容量上限的溢出数量，未超容直接返回空列表
        val overflowCount = mailCollection.size - maxInboxCount
        if (overflowCount <= 0) {
            return emptyList()
        }
        // 2. 排除已锁定邮件后按淘汰优先级、时间升序与 ID 升序截取待淘汰列表
        val candidates = mailCollection
            .filter { !it.isLocked }
            .sortedWith(
                compareBy<DbMail> { evictionPriority(it) }
                    .thenBy { it.createdAt.toEpochMilliseconds() }
                    .thenBy { it._id },
            )
        return candidates.take(overflowCount).map { it._id }
    }

    private fun evictionPriority(mailDoc: DbMail): Int {
        return when {
            mailDoc.isRead && !mailDoc.hasClaimableReward -> 0
            mailDoc.isRead -> 1
            else -> 2
        }
    }

    private suspend fun mergeGlobalMails(
        state: MailActorState,
        newGlobalMails: List<MailActorSyncGlobalTemplate>,
    ) {
        // 1. 提取收件箱内已合并过的全服邮件 ID 集合，用于幂等去重
        if (newGlobalMails.isEmpty()) {
            return
        }
        val existingGlobalIdSet = state.mailId2DocMap.values
            .mapNotNull { doc -> if (doc.globalMailId > 0L) doc.globalMailId else null }
            .toHashSet()
        // 2. 将未领取的全服邮件模板逐条转为个人邮件落库并写入内存
        var insertedAny = false
        for (globalTpl in newGlobalMails) {
            if (globalTpl.globalMailId in existingGlobalIdSet) {
                continue
            }
            val rewardList = globalTpl.rewardsList.map { MailRewardEntry.fromProto(it) }
            val initialFlag = if (rewardList.isEmpty()) DbMail.FLAG_CLAIMED else 0
            val mailId = idService.newMailId()
            val dbMail = DbMail(
                _id = mailId,
                playerId = state.playerId,
                globalMailId = globalTpl.globalMailId,
                templateKey = MailConfigModule.TEMPLATE_GM_CUSTOM,
                title = globalTpl.title,
                content = globalTpl.content,
                flag = initialFlag,
                rewards = rewardList,
                createdAt = Instant.fromEpochMilliseconds(globalTpl.createdAtMs),
                expireAt = Instant.fromEpochMilliseconds(globalTpl.expireAtMs),
            )
            Db.dbMail.insert(dbMail)
            state.mailId2DocMap[mailId] = dbMail
            existingGlobalIdSet.add(globalTpl.globalMailId)
            insertedAny = true
        }
        // 3. 若有新增入箱记录则执行收件箱容量上限淘汰
        if (insertedAny) {
            enforceInboxLimit(state)
        }
    }

    private suspend fun enforceInboxLimit(state: MailActorState): List<Long> {
        val evictedIds = selectEvictionMailIds(state.mailId2DocMap.values, MailConfigModule.maxInboxCount)
        if (evictedIds.isEmpty()) {
            return emptyList()
        }
        Db.dbMail.deleteMany(Filters.`in`("_id", evictedIds))
        for (mailId in evictedIds) {
            state.mailId2DocMap.remove(mailId)
        }
        logger.debug { "个人收件箱超容自动淘汰邮件: playerId=${state.playerId}, evictedCount=${evictedIds.size}" }
        return evictedIds
    }

    private fun purgeExpiredInMemory(state: MailActorState, nowMillis: Long) {
        val iterator = state.mailId2DocMap.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.expireAt.toEpochMilliseconds() <= nowMillis) {
                iterator.remove()
            }
        }
    }

    private fun touchActive(actor: MailActor) {
        // 1. 刷新最近活跃物理时间戳并取消旧的空闲检查定时任务
        val state = actor.state
        val nowPhysical = System.currentTimeMillis()
        state.lastActiveAtMs = nowPhysical
        state.idleTimerJob?.cancel()
        // 2. 启动新一轮 10 分钟空闲卸载延迟检测任务
        val actorId = actor.actorId
        state.idleTimerJob = CoroutineScope(Dispatcher.Scheduler).launch(
            CallOriginContext(CallOrigin.formatComponent("MailPlayerBoxManager.idle")),
        ) {
            delay(IDLE_UNLOAD_MILLIS)
            actorManagerService.postProto(
                actorId,
                MailActorIdleCheckAsk.newBuilder().setLastActiveAtMs(nowPhysical).build(),
            )
        }
    }
}
