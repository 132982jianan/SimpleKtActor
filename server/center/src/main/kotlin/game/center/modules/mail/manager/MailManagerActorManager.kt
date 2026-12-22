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
    private suspend fun ensureLoaded(mailManagerActor: MailManagerActor): MailManagerActorState {
        // 1. 懒初始化状态，若已加载直接返回
        if (!mailManagerActor.hasState()) {
            mailManagerActor.state = MailManagerActorState()
        }
        val mailManagerActorState = mailManagerActor.state
        if (mailManagerActorState.initialized) {
            return mailManagerActorState
        }
        // 2. 从 MongoDB 加载全部未过期全服邮件模板到内存池
        val nowMillis = GameClock.nowMillis()
        val loadedGlobals = Db.dbGlobalMail.findMany(
            Filters.gt(DbGlobalMail::expireAt.name, Date(nowMillis)),
        )
        mailManagerActorState.globalMailId2DocMap.clear()
        for (globalMailDoc in loadedGlobals.sortedBy { it._id }) {
            mailManagerActorState.globalMailId2DocMap[globalMailDoc._id] = globalMailDoc
        }
        mailManagerActorState.initialized = true

        // 3. 启动每小时定时清理过期邮件调度器并注册停服取消钩子
        mailManagerActorState.cleanTimerJob?.cancel()
        mailManagerActorState.cleanTimerJob = CoroutineScope(Dispatcher.Scheduler).launch(
            CallOriginContext(CallOrigin.formatComponent("MailManagerActor.clean")),
        ) {
            while (isActive) {
                delay(1.hours)
                actorManagerService.postProto(MailManagerActorId, MailManagerCleanTickAsk.getDefaultInstance())
            }
        }
        mailManagerActor.onClose {
            mailManagerActorState.cleanTimerJob?.cancel()
            mailManagerActorState.cleanTimerJob = null
        }
        logger.info { "MailManagerActor 初始化完成: activeGlobalMails=${mailManagerActorState.globalMailId2DocMap.size}" }
        return mailManagerActorState
    }

    /*
     功能：响应启动预热通知，确保全服邮件模板已加载并启动每小时定时清理调度器。
     */
    suspend fun handleInitFromDatabase(mailManagerActor: MailManagerActor) {
        ensureLoaded(mailManagerActor)
    }

    /*
     功能：执行全服邮件与个人邮件的过期清理，并广播通知内存中活跃的 MailActor 同步剔除过期记录。
     */
    suspend fun handleCleanExpired(
        mailManagerActor: MailManagerActor,
        centerMailCleanExpiredAsk: CenterMailCleanExpiredAsk,
    ): CenterMailCleanExpiredAnswer {
        // 1. 确定截止时间并清理内存全服模板池中的过期项
        val mailManagerActorState = ensureLoaded(mailManagerActor)
        val cutoffMillis = if (centerMailCleanExpiredAsk.cutoffMillis > 0L) centerMailCleanExpiredAsk.cutoffMillis else GameClock.nowMillis()
        val cutoffDate = Date(cutoffMillis)

        val iterator = mailManagerActorState.globalMailId2DocMap.entries.iterator()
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
        mailManagerActor: MailManagerActor,
        centerMailSendGlobalAsk: CenterMailSendGlobalAsk,
    ): CenterMailSendGlobalAnswer {
        // 1. 校验标题与正文非空，并规范化有效期、附件及目标创角时间区间
        val mailManagerActorState = ensureLoaded(mailManagerActor)
        val title = centerMailSendGlobalAsk.title.trim()
        val content = centerMailSendGlobalAsk.content.trim()
        if (title.isEmpty() || content.isEmpty()) {
            return CenterMailSendGlobalAnswer.newBuilder()
                .setOk(false)
                .setMessage("全服邮件标题与正文不能为空")
                .build()
        }
        val expireDays = if (centerMailSendGlobalAsk.expireDays > 0) centerMailSendGlobalAsk.expireDays.coerceAtMost(365) else MailConfigModule.defaultExpireDays
        val nowInstant = GameClock.now()
        val expireAt = nowInstant + expireDays.days
        val globalMailId = idService.newGlobalMailId()
        val rewards = centerMailSendGlobalAsk.rewardsList.map { MailRewardEntry.fromProto(it) }
        val minCreatedAt = if (centerMailSendGlobalAsk.minPlayerCreatedAtMs > 0L) Instant.fromEpochMilliseconds(centerMailSendGlobalAsk.minPlayerCreatedAtMs) else null
        val maxCreatedAt = if (centerMailSendGlobalAsk.maxPlayerCreatedAtMs > 0L) Instant.fromEpochMilliseconds(centerMailSendGlobalAsk.maxPlayerCreatedAtMs) else null
        val operator = centerMailSendGlobalAsk.operator.ifBlank { "insight_gm" }

        // 2. O(1) 持久化全服邮件模板文档并写入内存模板池
        val globalMailDoc = DbGlobalMail(
            _id = globalMailId,
            title = title,
            content = content,
            rewards = rewards,
            minPlayerCreatedAt = minCreatedAt,
            maxPlayerCreatedAt = maxCreatedAt,
            createdAt = nowInstant,
            expireAt = expireAt,
            operator = operator,
        )
        Db.dbGlobalMail.insert(globalMailDoc)
        mailManagerActorState.globalMailId2DocMap[globalMailId] = globalMailDoc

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
    suspend fun handleListGlobal(mailManagerActor: MailManagerActor): CenterMailListGlobalAnswer {
        val mailManagerActorState = ensureLoaded(mailManagerActor)
        val nowMillis = GameClock.nowMillis()
        val answerBuilder = CenterMailListGlobalAnswer.newBuilder()
        for (globalMailDoc in mailManagerActorState.globalMailId2DocMap.values.sortedByDescending { it._id }) {
            if (globalMailDoc.expireAt.toEpochMilliseconds() > nowMillis) {
                answerBuilder.addMails(mailProtoManager.toGlobalMailView(globalMailDoc))
            }
        }
        return answerBuilder.build()
    }

    /*
     功能：撤回指定全服邮件模板（从内存模板池与 GlobalMail 集合移除）。
     */
    suspend fun handleDeleteGlobal(
        mailManagerActor: MailManagerActor,
        centerMailDeleteGlobalAsk: CenterMailDeleteGlobalAsk,
    ): CenterMailDeleteGlobalAnswer {
        // 1. 从内存模板池与数据库集合中同步删除目标全服邮件模板
        val mailManagerActorState = ensureLoaded(mailManagerActor)
        val removed = mailManagerActorState.globalMailId2DocMap.remove(centerMailDeleteGlobalAsk.globalMailId)
        val deletedCount = Db.dbGlobalMail.deleteMany(Filters.eq("_id", centerMailDeleteGlobalAsk.globalMailId))
        // 2. 校验是否命中删除记录并返回运维响应
        if (removed == null && deletedCount == 0L) {
            return CenterMailDeleteGlobalAnswer.newBuilder()
                .setOk(false)
                .setMessage("目标全服邮件模板不存在或已撤回")
                .build()
        }
        logger.info { "撤回全服邮件模板成功: globalMailId=${centerMailDeleteGlobalAsk.globalMailId}" }
        return CenterMailDeleteGlobalAnswer.newBuilder()
            .setOk(true)
            .setMessage("已撤回全服邮件模板")
            .build()
    }

    /*
     功能：系统或运维向指定玩家列表定向发送邮件，逐个路由至目标玩家的 MailActor 串行入箱。
     */
    suspend fun handleSendPlayer(
        mailManagerActor: MailManagerActor,
        centerMailSendPlayerAsk: CenterMailSendPlayerAsk,
    ): CenterMailSendPlayerAnswer {
        // 1. 校验收件人列表非空，结合模板配置补全标题、正文、有效期与初始标志位
        ensureLoaded(mailManagerActor)
        if (centerMailSendPlayerAsk.targetPlayerIdsCount == 0) {
            return CenterMailSendPlayerAnswer.newBuilder()
                .setOk(false)
                .setMessage("目标玩家列表不能为空")
                .build()
        }
        val templateConfig = if (centerMailSendPlayerAsk.templateKey.isNotBlank()) {
            MailConfigModule.getTemplate(centerMailSendPlayerAsk.templateKey)
        } else {
            null
        }
        val title = centerMailSendPlayerAsk.title.trim().ifEmpty { templateConfig?.defaultTitle ?: "系统邮件" }
        val content = centerMailSendPlayerAsk.content.trim().ifEmpty { templateConfig?.defaultContent ?: "" }
        val expireDays = when {
            centerMailSendPlayerAsk.expireDays > 0 -> centerMailSendPlayerAsk.expireDays.coerceAtMost(365)
            templateConfig != null -> templateConfig.expireDays
            else -> MailConfigModule.defaultExpireDays
        }
        val nowInstant = GameClock.now()
        val createdAtMillis = nowInstant.toEpochMilliseconds()
        val expireAtMillis = (nowInstant + expireDays.days).toEpochMilliseconds()
        var initialFlag = 0
        if (centerMailSendPlayerAsk.rewardsCount == 0) {
            initialFlag = initialFlag or DbMail.FLAG_CLAIMED
        }
        if (centerMailSendPlayerAsk.showOnly) {
            initialFlag = initialFlag or DbMail.FLAG_SHOW_ONLY
        }

        // 2. 去重遍历目标玩家列表，逐个调用其 MailActor 串行投递并统计成功数
        var sentCount = 0
        for (targetPlayerId in centerMailSendPlayerAsk.targetPlayerIdsList.distinct()) {
            if (targetPlayerId <= 0L) {
                continue
            }
            val mailActorDeliverAsk = MailActorDeliverAsk.newBuilder()
                .setPlayerId(targetPlayerId)
                .setTemplateKey(centerMailSendPlayerAsk.templateKey)
                .setTitle(title)
                .setContent(content)
                .addAllRewards(centerMailSendPlayerAsk.rewardsList)
                .setCreatedAtMs(createdAtMillis)
                .setExpireAtMs(expireAtMillis)
                .setFlag(initialFlag)
                .setGlobalMailId(0L)
                .setMailCategory(centerMailSendPlayerAsk.mailCategory)
                .setExtraJson(centerMailSendPlayerAsk.extraJson)
                .build()
            val mailActorDeliverAnswer = actorManagerService.callProto<MailActorId, MailActorDeliverAsk, MailActorDeliverAnswer>(
                MailActorId(targetPlayerId),
                mailActorDeliverAsk,
            )
            if (mailActorDeliverAnswer != null && mailActorDeliverAnswer.ok) {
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
        mailManagerActor: MailManagerActor,
        centerMailListAsk: CenterMailListAsk,
    ): CenterMailListAnswer {
        // 1. 按玩家上次拉取游标与创角时间筛选待合并的新增全服邮件模板
        val mailManagerActorState = ensureLoaded(mailManagerActor)
        val (matchedTemplates, latestGlobalId) = collectPendingGlobals(
            state = mailManagerActorState,
            lastPulledGlobalMailId = centerMailListAsk.lastPulledGlobalMailId,
            playerCreatedAtMs = centerMailListAsk.playerCreatedAtMs,
            nowMillis = GameClock.nowMillis(),
        )
        // 2. 路由至玩家个人 MailActor 完成增量合并并获取收件箱列表与新游标
        val mailActorListWithGlobalsAsk = MailActorListWithGlobalsAsk.newBuilder()
            .setPlayerId(centerMailListAsk.playerId)
            .setLastPulledGlobalMailId(centerMailListAsk.lastPulledGlobalMailId)
            .addAllNewGlobalMails(matchedTemplates)
            .setLatestGlobalMailId(latestGlobalId)
            .build()
        val mailActorListWithGlobalsAnswer =
            actorManagerService.callProto<MailActorId, MailActorListWithGlobalsAsk, MailActorListWithGlobalsAnswer>(
                MailActorId(centerMailListAsk.playerId),
                mailActorListWithGlobalsAsk,
            ) ?: return CenterMailListAnswer.getDefaultInstance()
        return CenterMailListAnswer.newBuilder()
            .setResponse(mailActorListWithGlobalsAnswer.response)
            .setNewLastPulledGlobalMailId(mailActorListWithGlobalsAnswer.newLastPulledGlobalMailId)
            .build()
    }

    /*
     功能：计算目标玩家待拉取的新增全服邮件模板，委托其 MailActor 合并并返回登录红点摘要。
     */
    suspend fun handleSummaryForPlayer(
        mailManagerActor: MailManagerActor,
        centerMailSummaryAsk: CenterMailSummaryAsk,
    ): CenterMailSummaryAnswer {
        // 1. 按玩家上次拉取游标与创角时间筛选待合并的新增全服邮件模板
        val mailManagerActorState = ensureLoaded(mailManagerActor)
        val (matchedTemplates, latestGlobalId) = collectPendingGlobals(
            state = mailManagerActorState,
            lastPulledGlobalMailId = centerMailSummaryAsk.lastPulledGlobalMailId,
            playerCreatedAtMs = centerMailSummaryAsk.playerCreatedAtMs,
            nowMillis = GameClock.nowMillis(),
        )
        // 2. 路由至玩家个人 MailActor 合并后返回邮箱红点摘要与推进后的游标
        val mailActorSummaryWithGlobalsAsk = MailActorSummaryWithGlobalsAsk.newBuilder()
            .setPlayerId(centerMailSummaryAsk.playerId)
            .setLastPulledGlobalMailId(centerMailSummaryAsk.lastPulledGlobalMailId)
            .addAllNewGlobalMails(matchedTemplates)
            .setLatestGlobalMailId(latestGlobalId)
            .build()
        val mailActorSummaryWithGlobalsAnswer =
            actorManagerService.callProto<MailActorId, MailActorSummaryWithGlobalsAsk, MailActorSummaryWithGlobalsAnswer>(
                MailActorId(centerMailSummaryAsk.playerId),
                mailActorSummaryWithGlobalsAsk,
            ) ?: return CenterMailSummaryAnswer.getDefaultInstance()
        return CenterMailSummaryAnswer.newBuilder()
            .setSummary(mailActorSummaryWithGlobalsAnswer.summary)
            .setNewLastPulledGlobalMailId(mailActorSummaryWithGlobalsAnswer.newLastPulledGlobalMailId)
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
        for (globalMailDoc in state.globalMailId2DocMap.values.sortedBy { it._id }) {
            if (globalMailDoc._id <= lastPulledGlobalMailId) {
                continue
            }
            if (globalMailDoc.expireAt.toEpochMilliseconds() <= nowMillis) {
                continue
            }
            if (globalMailDoc._id > latestGlobalId) {
                latestGlobalId = globalMailDoc._id
            }
            // 2. 校验玩家创角时间区间限制，命中则转换为增量同步模板
            val minCreatedAtMillis = globalMailDoc.minPlayerCreatedAt?.toEpochMilliseconds()
            val maxCreatedAtMillis = globalMailDoc.maxPlayerCreatedAt?.toEpochMilliseconds()
            if (playerCreatedAtMs > 0L) {
                if (minCreatedAtMillis != null && playerCreatedAtMs < minCreatedAtMillis) {
                    continue
                }
                if (maxCreatedAtMillis != null && playerCreatedAtMs > maxCreatedAtMillis) {
                    continue
                }
            }
            val templateBuilder = MailActorSyncGlobalTemplate.newBuilder()
                .setGlobalMailId(globalMailDoc._id)
                .setTitle(globalMailDoc.title)
                .setContent(globalMailDoc.content)
                .setCreatedAtMs(globalMailDoc.createdAt.toEpochMilliseconds())
                .setExpireAtMs(globalMailDoc.expireAt.toEpochMilliseconds())
            for (rewardEntry in globalMailDoc.rewards) {
                templateBuilder.addRewards(rewardEntry.toProto())
            }
            matched.add(templateBuilder.build())
        }
        return matched to latestGlobalId
    }
}
