package game.center.modules.mail.manager

import com.mongodb.client.model.Filters
import game.center.modules.mail.actor.MailActorId
import game.center.modules.mail.actor.MailManagerActor
import game.center.modules.mail.actor.MailManagerActorId
import game.center.modules.mail.actor.MailManagerActorState
import game.center.modules.player.CenterPlayerService
import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.db.DbGlobalMail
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
import game.proto.MailSummaryPush
import game.rpc.proto.CenterMailCleanExpiredAnswer
import game.rpc.proto.CenterMailCleanExpiredAsk
import game.rpc.proto.CenterMailDeleteGlobalAnswer
import game.rpc.proto.CenterMailDeleteGlobalAsk
import game.rpc.proto.CenterMailListAnswer
import game.rpc.proto.CenterMailListAsk
import game.rpc.proto.CenterMailListGlobalAnswer
import game.rpc.proto.CenterMailSendGlobalAnswer
import game.rpc.proto.CenterMailSendGlobalAsk
import game.rpc.proto.CenterMailSendPlayerAnswer
import game.rpc.proto.CenterMailSendPlayerAsk
import game.rpc.proto.CenterMailSummaryAnswer
import game.rpc.proto.CenterMailSummaryAsk
import game.rpc.proto.MailActorDeliverAnswer
import game.rpc.proto.MailActorDeliverAsk
import game.rpc.proto.MailActorEvictExpiredAsk
import game.rpc.proto.MailActorListWithGlobalsAnswer
import game.rpc.proto.MailActorListWithGlobalsAsk
import game.rpc.proto.MailActorSummaryWithGlobalsAnswer
import game.rpc.proto.MailActorSummaryWithGlobalsAsk
import game.rpc.proto.MailActorSyncGlobalTemplate
import game.rpc.proto.MailManagerCleanTickAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.Date
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/*
 功能：全局邮件管理器 MailManagerActor 核心业务实现，维护全服邮件模板池、O(1) 全服发件、定向路由与 30 天定时/GM 回拨前过期清理。
 */
object MailManagerActorManager : IService {
    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    private val mailProtoManager: MailProtoManager
        get() = SingletonFactory.getInst(MailProtoManager::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：确保 MailManagerActor 状态已初始化，首次访问时从 MongoDB 加载活跃全服邮件模板并启动每小时定时清理调度器。
     */
    private suspend fun ensureLoaded(actor: MailManagerActor): MailManagerActorState {
        // 1. 懒初始化状态，若已加载直接返回
        if (!actor.hasState()) {
            actor.state = MailManagerActorState()
        }
        val state = actor.state
        if (state.initialized) {
            return state
        }
        // 2. 从 MongoDB 加载全部未过期全服邮件模板到内存池
        val nowMillis = GameClock.nowMillis()
        val loadedGlobals = Db.dbGlobalMail.findMany(
            Filters.gt(DbGlobalMail::expireAt.name, Date(nowMillis)),
        )
        state.globalMailId2DocMap.clear()
        for (doc in loadedGlobals.sortedBy { it._id }) {
            state.globalMailId2DocMap[doc._id] = doc
        }
        state.initialized = true

        // 3. 启动每小时定时清理过期邮件调度器并注册停服取消钩子
        state.cleanTimerJob?.cancel()
        state.cleanTimerJob = CoroutineScope(Dispatcher.Scheduler).launch(
            CallOriginContext(CallOrigin.formatComponent("MailManagerActor.clean")),
        ) {
            while (isActive) {
                delay(1.hours)
                actorManagerService.postProto(MailManagerActorId, MailManagerCleanTickAsk.getDefaultInstance())
            }
        }
        actor.onClose {
            state.cleanTimerJob?.cancel()
            state.cleanTimerJob = null
        }
        logger.info { "MailManagerActor 初始化完成: activeGlobalMails=${state.globalMailId2DocMap.size}" }
        return state
    }

    /*
     功能：响应启动预热通知，确保全服邮件模板已加载并启动每小时定时清理调度器。
     */
    suspend fun handleInitFromDatabase(actor: MailManagerActor) {
        ensureLoaded(actor)
    }

    /*
     功能：执行全服邮件与个人邮件的过期清理，并广播通知内存中活跃的 MailActor 同步剔除过期记录。
     */
    suspend fun handleCleanExpired(
        actor: MailManagerActor,
        ask: CenterMailCleanExpiredAsk,
    ): CenterMailCleanExpiredAnswer {
        // 1. 确定截止时间并清理内存全服模板池中的过期项
        val state = ensureLoaded(actor)
        val cutoffMillis = if (ask.cutoffMillis > 0L) ask.cutoffMillis else GameClock.nowMillis()
        val cutoffDate = Date(cutoffMillis)

        val iterator = state.globalMailId2DocMap.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.expireAt.toEpochMilliseconds() <= cutoffMillis) {
                iterator.remove()
            }
        }

        // 2. 批量删除 MongoDB 过期个人与全服邮件，并广播所有活跃 MailActor 同步剔除内存缓存
        val deletedPersonal = Db.dbMail.deleteMany(Filters.lte(DbMail::expireAt.name, cutoffDate))
        val deletedGlobal = Db.dbGlobalMail.deleteMany(Filters.lte(DbGlobalMail::expireAt.name, cutoffDate))
        actorManagerService.broadcastProto(
            MailActorId::class,
            MailActorEvictExpiredAsk.newBuilder().setCutoffMillis(cutoffMillis).build(),
        )
        logger.info {
            "过期邮件清理完成: cutoffMillis=$cutoffMillis, deletedPersonal=$deletedPersonal, deletedGlobal=$deletedGlobal"
        }
        return CenterMailCleanExpiredAnswer.newBuilder()
            .setDeletedPersonalCount(deletedPersonal)
            .setDeletedGlobalCount(deletedGlobal)
            .build()
    }

    /*
     功能：发布全服邮件模板（O(1) 写入 1 条 GlobalMail 文档），刷新内存模板池并向全服在线玩家广播红点提示。
     */
    suspend fun handleSendGlobal(
        actor: MailManagerActor,
        ask: CenterMailSendGlobalAsk,
    ): CenterMailSendGlobalAnswer {
        // 1. 校验标题与正文非空，并规范化有效期、附件及目标创角时间区间
        val state = ensureLoaded(actor)
        val title = ask.title.trim()
        val content = ask.content.trim()
        if (title.isEmpty() || content.isEmpty()) {
            return CenterMailSendGlobalAnswer.newBuilder()
                .setOk(false)
                .setMessage("全服邮件标题与正文不能为空")
                .build()
        }
        val expireDays = if (ask.expireDays > 0) ask.expireDays.coerceAtMost(365) else MailConfigModule.defaultExpireDays
        val now = GameClock.now()
        val expireAt = now + expireDays.days
        val globalMailId = idService.newGlobalMailId()
        val rewards = ask.rewardsList.map { MailRewardEntry.fromProto(it) }
        val minCreatedAt = if (ask.minPlayerCreatedAtMs > 0L) Instant.fromEpochMilliseconds(ask.minPlayerCreatedAtMs) else null
        val maxCreatedAt = if (ask.maxPlayerCreatedAtMs > 0L) Instant.fromEpochMilliseconds(ask.maxPlayerCreatedAtMs) else null
        val operator = ask.operator.ifBlank { "insight_gm" }

        // 2. O(1) 持久化全服邮件模板文档并写入内存模板池
        val doc = DbGlobalMail(
            _id = globalMailId,
            title = title,
            content = content,
            rewards = rewards,
            minPlayerCreatedAt = minCreatedAt,
            maxPlayerCreatedAt = maxCreatedAt,
            createdAt = now,
            expireAt = expireAt,
            operator = operator,
        )
        Db.dbGlobalMail.insert(doc)
        state.globalMailId2DocMap[globalMailId] = doc

        // 3. 向全服在线玩家广播邮箱红点提示并返回发布结果
        // 向在线玩家广播红点提示（unread >= 1），玩家点开邮箱时按游标增量合并。
        centerPlayerService.postAllGameBroadcastOnline(
            MailSummaryPush.newBuilder()
                .setTotalCount(1)
                .setUnreadCount(1)
                .setUnclaimedCount(if (rewards.isNotEmpty()) 1 else 0)
                .build(),
        )
        logger.info { "发布全服邮件成功: globalMailId=$globalMailId, title=$title, operator=$operator" }
        return CenterMailSendGlobalAnswer.newBuilder()
            .setOk(true)
            .setGlobalMailId(globalMailId)
            .setMessage("全服邮件已发布")
            .build()
    }

    /*
     功能：查询当前所有未过期的全服邮件模板列表。
     */
    suspend fun handleListGlobal(actor: MailManagerActor): CenterMailListGlobalAnswer {
        val state = ensureLoaded(actor)
        val nowMillis = GameClock.nowMillis()
        val builder = CenterMailListGlobalAnswer.newBuilder()
        for (doc in state.globalMailId2DocMap.values.sortedByDescending { it._id }) {
            if (doc.expireAt.toEpochMilliseconds() > nowMillis) {
                builder.addMails(mailProtoManager.toGlobalMailView(doc))
            }
        }
        return builder.build()
    }

    /*
     功能：撤回指定全服邮件模板（从内存模板池与 GlobalMail 集合移除）。
     */
    suspend fun handleDeleteGlobal(
        actor: MailManagerActor,
        ask: CenterMailDeleteGlobalAsk,
    ): CenterMailDeleteGlobalAnswer {
        // 1. 从内存模板池与数据库集合中同步删除目标全服邮件模板
        val state = ensureLoaded(actor)
        val removed = state.globalMailId2DocMap.remove(ask.globalMailId)
        val deletedCount = Db.dbGlobalMail.deleteMany(Filters.eq("_id", ask.globalMailId))
        // 2. 校验是否命中删除记录并返回运维响应
        if (removed == null && deletedCount == 0L) {
            return CenterMailDeleteGlobalAnswer.newBuilder()
                .setOk(false)
                .setMessage("目标全服邮件模板不存在或已撤回")
                .build()
        }
        logger.info { "撤回全服邮件模板成功: globalMailId=${ask.globalMailId}" }
        return CenterMailDeleteGlobalAnswer.newBuilder()
            .setOk(true)
            .setMessage("已撤回全服邮件模板")
            .build()
    }

    /*
     功能：系统或运维向指定玩家列表定向发送邮件，逐个路由至目标玩家的 MailActor 串行入箱。
     */
    suspend fun handleSendPlayer(
        actor: MailManagerActor,
        ask: CenterMailSendPlayerAsk,
    ): CenterMailSendPlayerAnswer {
        // 1. 校验收件人列表非空，结合模板配置补全标题、正文、有效期与初始标志位
        ensureLoaded(actor)
        if (ask.targetPlayerIdsCount == 0) {
            return CenterMailSendPlayerAnswer.newBuilder()
                .setOk(false)
                .setMessage("目标玩家列表不能为空")
                .build()
        }
        val templateConfig = if (ask.templateKey.isNotBlank()) {
            MailConfigModule.getTemplate(ask.templateKey)
        } else {
            null
        }
        val title = ask.title.trim().ifEmpty { templateConfig?.defaultTitle ?: "系统邮件" }
        val content = ask.content.trim().ifEmpty { templateConfig?.defaultContent ?: "" }
        val expireDays = when {
            ask.expireDays > 0 -> ask.expireDays.coerceAtMost(365)
            templateConfig != null -> templateConfig.expireDays
            else -> MailConfigModule.defaultExpireDays
        }
        val now = GameClock.now()
        val createdAtMs = now.toEpochMilliseconds()
        val expireAtMs = (now + expireDays.days).toEpochMilliseconds()
        var initialFlag = 0
        if (ask.rewardsCount == 0) {
            initialFlag = initialFlag or DbMail.FLAG_CLAIMED
        }
        if (ask.showOnly) {
            initialFlag = initialFlag or DbMail.FLAG_SHOW_ONLY
        }

        // 2. 去重遍历目标玩家列表，逐个调用其 MailActor 串行投递并统计成功数
        var sentCount = 0
        for (targetPlayerId in ask.targetPlayerIdsList.distinct()) {
            if (targetPlayerId <= 0L) {
                continue
            }
            val deliverAsk = MailActorDeliverAsk.newBuilder()
                .setPlayerId(targetPlayerId)
                .setTemplateKey(ask.templateKey)
                .setTitle(title)
                .setContent(content)
                .addAllRewards(ask.rewardsList)
                .setCreatedAtMs(createdAtMs)
                .setExpireAtMs(expireAtMs)
                .setFlag(initialFlag)
                .setGlobalMailId(0L)
                .setMailCategory(ask.mailCategory)
                .setExtraJson(ask.extraJson)
                .build()
            val deliverAnswer = actorManagerService.callProto<MailActorId, MailActorDeliverAsk, MailActorDeliverAnswer>(
                MailActorId(targetPlayerId),
                deliverAsk,
            )
            if (deliverAnswer != null && deliverAnswer.ok) {
                sentCount++
            }
        }
        return CenterMailSendPlayerAnswer.newBuilder()
            .setOk(sentCount > 0)
            .setSentCount(sentCount)
            .setMessage("成功投递 $sentCount 封邮件")
            .build()
    }

    /*
     功能：计算目标玩家待拉取的新增全服邮件模板，委托其 MailActor 合并并返回个人收件箱列表。
     */
    suspend fun handleListForPlayer(
        actor: MailManagerActor,
        ask: CenterMailListAsk,
    ): CenterMailListAnswer {
        // 1. 按玩家上次拉取游标与创角时间筛选待合并的新增全服邮件模板
        val state = ensureLoaded(actor)
        val (matchedTemplates, latestGlobalId) = collectPendingGlobals(
            state = state,
            lastPulledGlobalMailId = ask.lastPulledGlobalMailId,
            playerCreatedAtMs = ask.playerCreatedAtMs,
            nowMillis = GameClock.nowMillis(),
        )
        // 2. 路由至玩家个人 MailActor 完成增量合并并获取收件箱列表与新游标
        val innerAsk = MailActorListWithGlobalsAsk.newBuilder()
            .setPlayerId(ask.playerId)
            .setLastPulledGlobalMailId(ask.lastPulledGlobalMailId)
            .addAllNewGlobalMails(matchedTemplates)
            .setLatestGlobalMailId(latestGlobalId)
            .build()
        val innerAnswer = actorManagerService.callProto<MailActorId, MailActorListWithGlobalsAsk, MailActorListWithGlobalsAnswer>(
            MailActorId(ask.playerId),
            innerAsk,
        ) ?: return CenterMailListAnswer.getDefaultInstance()
        return CenterMailListAnswer.newBuilder()
            .setResponse(innerAnswer.response)
            .setNewLastPulledGlobalMailId(innerAnswer.newLastPulledGlobalMailId)
            .build()
    }

    /*
     功能：计算目标玩家待拉取的新增全服邮件模板，委托其 MailActor 合并并返回登录红点摘要。
     */
    suspend fun handleSummaryForPlayer(
        actor: MailManagerActor,
        ask: CenterMailSummaryAsk,
    ): CenterMailSummaryAnswer {
        // 1. 按玩家上次拉取游标与创角时间筛选待合并的新增全服邮件模板
        val state = ensureLoaded(actor)
        val (matchedTemplates, latestGlobalId) = collectPendingGlobals(
            state = state,
            lastPulledGlobalMailId = ask.lastPulledGlobalMailId,
            playerCreatedAtMs = ask.playerCreatedAtMs,
            nowMillis = GameClock.nowMillis(),
        )
        // 2. 路由至玩家个人 MailActor 合并后返回邮箱红点摘要与推进后的游标
        val innerAsk = MailActorSummaryWithGlobalsAsk.newBuilder()
            .setPlayerId(ask.playerId)
            .setLastPulledGlobalMailId(ask.lastPulledGlobalMailId)
            .addAllNewGlobalMails(matchedTemplates)
            .setLatestGlobalMailId(latestGlobalId)
            .build()
        val innerAnswer = actorManagerService.callProto<MailActorId, MailActorSummaryWithGlobalsAsk, MailActorSummaryWithGlobalsAnswer>(
            MailActorId(ask.playerId),
            innerAsk,
        ) ?: return CenterMailSummaryAnswer.getDefaultInstance()
        return CenterMailSummaryAnswer.newBuilder()
            .setSummary(innerAnswer.summary)
            .setNewLastPulledGlobalMailId(innerAnswer.newLastPulledGlobalMailId)
            .build()
    }

    /*
     功能：纯函数筛选匹配某玩家的新增未过期全服邮件模板与最新游标（方便单测直接验证）。
     */
    fun collectPendingGlobals(
        state: MailManagerActorState,
        lastPulledGlobalMailId: Long,
        playerCreatedAtMs: Long,
        nowMillis: Long,
    ): Pair<List<MailActorSyncGlobalTemplate>, Long> {
        // 1. 按 ID 升序遍历模板池，过滤已拉取或已过期的全服邮件并推进最新游标
        var latestGlobalId = lastPulledGlobalMailId
        val matched = ArrayList<MailActorSyncGlobalTemplate>()
        for (doc in state.globalMailId2DocMap.values.sortedBy { it._id }) {
            if (doc._id <= lastPulledGlobalMailId) {
                continue
            }
            if (doc.expireAt.toEpochMilliseconds() <= nowMillis) {
                continue
            }
            if (doc._id > latestGlobalId) {
                latestGlobalId = doc._id
            }
            // 2. 校验玩家创角时间区间限制，命中则转换为增量同步模板
            val minAt = doc.minPlayerCreatedAt?.toEpochMilliseconds()
            val maxAt = doc.maxPlayerCreatedAt?.toEpochMilliseconds()
            if (playerCreatedAtMs > 0L) {
                if (minAt != null && playerCreatedAtMs < minAt) {
                    continue
                }
                if (maxAt != null && playerCreatedAtMs > maxAt) {
                    continue
                }
            }
            val tplBuilder = MailActorSyncGlobalTemplate.newBuilder()
                .setGlobalMailId(doc._id)
                .setTitle(doc.title)
                .setContent(doc.content)
                .setCreatedAtMs(doc.createdAt.toEpochMilliseconds())
                .setExpireAtMs(doc.expireAt.toEpochMilliseconds())
            for (rewardEntry in doc.rewards) {
                tplBuilder.addRewards(rewardEntry.toProto())
            }
            matched.add(tplBuilder.build())
        }
        return matched to latestGlobalId
    }
}
