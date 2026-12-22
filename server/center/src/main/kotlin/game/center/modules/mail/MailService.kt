package game.center.modules.mail

import game.center.modules.mail.actor.MailActor
import game.center.modules.mail.actor.MailActorId
import game.center.modules.mail.actor.MailManagerActor
import game.center.modules.mail.actor.MailManagerActorId
import game.center.modules.mail.manager.MailManagerActorManager
import game.center.modules.mail.manager.MailPlayerBoxManager
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.MailClaimReq
import game.proto.MailClaimResp
import game.proto.MailDeleteReq
import game.proto.MailDeleteResp
import game.proto.MailLockReq
import game.proto.MailLockResp
import game.proto.MailMarkReq
import game.proto.MailMarkResp
import game.proto.MailReadReq
import game.proto.MailReadResp
import game.rpc.proto.CenterMailClaimAnswer
import game.rpc.proto.CenterMailClaimAsk
import game.rpc.proto.CenterMailCleanExpiredAnswer
import game.rpc.proto.CenterMailCleanExpiredAsk
import game.rpc.proto.CenterMailDeleteAnswer
import game.rpc.proto.CenterMailDeleteAsk
import game.rpc.proto.CenterMailDeleteGlobalAnswer
import game.rpc.proto.CenterMailDeleteGlobalAsk
import game.rpc.proto.CenterMailListAnswer
import game.rpc.proto.CenterMailListAsk
import game.rpc.proto.CenterMailListGlobalAnswer
import game.rpc.proto.CenterMailListGlobalAsk
import game.rpc.proto.CenterMailLockAnswer
import game.rpc.proto.CenterMailLockAsk
import game.rpc.proto.CenterMailMarkAnswer
import game.rpc.proto.CenterMailMarkAsk
import game.rpc.proto.CenterMailReadAnswer
import game.rpc.proto.CenterMailReadAsk
import game.rpc.proto.CenterMailSendGlobalAnswer
import game.rpc.proto.CenterMailSendGlobalAsk
import game.rpc.proto.CenterMailSendPlayerAnswer
import game.rpc.proto.CenterMailSendPlayerAsk
import game.rpc.proto.CenterMailSummaryAnswer
import game.rpc.proto.CenterMailSummaryAsk
import game.rpc.proto.MailActorDeliverAnswer
import game.rpc.proto.MailActorDeliverAsk
import game.rpc.proto.MailActorEvictExpiredAnswer
import game.rpc.proto.MailActorEvictExpiredAsk
import game.rpc.proto.MailActorIdleCheckAnswer
import game.rpc.proto.MailActorIdleCheckAsk
import game.rpc.proto.MailActorListWithGlobalsAnswer
import game.rpc.proto.MailActorListWithGlobalsAsk
import game.rpc.proto.MailActorSummaryWithGlobalsAnswer
import game.rpc.proto.MailActorSummaryWithGlobalsAsk
import game.rpc.proto.MailManagerCleanTickAnswer
import game.rpc.proto.MailManagerInitAnswer
import game.rpc.proto.MailManagerInitAsk

/*
 功能：Center 通用邮件领域唯一对外入口，协调 MailManagerActor 与单玩家 MailActor 串行执行邮件业务。
 */
object MailService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val mailManagerActorManager: MailManagerActorManager
        get() = SingletonFactory.getInst(MailManagerActorManager::class.java)

    private val mailPlayerBoxManager: MailPlayerBoxManager
        get() = SingletonFactory.getInst(MailPlayerBoxManager::class.java)

    /*
     功能：Center 启动时触发 MailManagerActor 从 MongoDB 加载活跃全服邮件模板并启动过期清理调度。
     */
    suspend fun callMailManagerActorInitFromDatabase() {
        actorManagerService.callProto<MailManagerActorId, MailManagerInitAsk, MailManagerInitAnswer>(
            MailManagerActorId,
            MailManagerInitAsk.getDefaultInstance(),
        )
    }

    /*
     功能：转发客户端拉取个人收件箱邮件列表请求至 MailManagerActor（含自动合并全服邮件）。
     */
    suspend fun callMailList(centerMailListAsk: CenterMailListAsk): CenterMailListAnswer {
        return actorManagerService.callProto(MailManagerActorId, centerMailListAsk)
            ?: CenterMailListAnswer.getDefaultInstance()
    }

    /*
     功能：转发登录红点摘要查询请求至 MailManagerActor。
     */
    suspend fun callMailSummary(centerMailSummaryAsk: CenterMailSummaryAsk): CenterMailSummaryAnswer {
        return actorManagerService.callProto(MailManagerActorId, centerMailSummaryAsk)
            ?: CenterMailSummaryAnswer.getDefaultInstance()
    }

    /*
     功能：转发标记邮件已读请求至目标玩家 MailActor。
     */
    suspend fun callMailRead(centerMailReadAsk: CenterMailReadAsk): CenterMailReadAnswer {
        return actorManagerService.callProto(MailActorId(centerMailReadAsk.playerId), centerMailReadAsk)
            ?: CenterMailReadAnswer.getDefaultInstance()
    }

    /*
     功能：转发邮件锁定/解锁请求至目标玩家 MailActor。
     */
    suspend fun callMailLock(centerMailLockAsk: CenterMailLockAsk): CenterMailLockAnswer {
        return actorManagerService.callProto(MailActorId(centerMailLockAsk.playerId), centerMailLockAsk)
            ?: CenterMailLockAnswer.getDefaultInstance()
    }

    /*
     功能：转发邮件收藏/取消收藏请求至目标玩家 MailActor。
     */
    suspend fun callMailMark(centerMailMarkAsk: CenterMailMarkAsk): CenterMailMarkAnswer {
        return actorManagerService.callProto(MailActorId(centerMailMarkAsk.playerId), centerMailMarkAsk)
            ?: CenterMailMarkAnswer.getDefaultInstance()
    }

    /*
     功能：转发邮件领奖请求至目标玩家 MailActor。
     */
    suspend fun callMailClaim(centerMailClaimAsk: CenterMailClaimAsk): CenterMailClaimAnswer {
        return actorManagerService.callProto(MailActorId(centerMailClaimAsk.playerId), centerMailClaimAsk)
            ?: CenterMailClaimAnswer.getDefaultInstance()
    }

    /*
     功能：转发邮件删除请求至目标玩家 MailActor。
     */
    suspend fun callMailDelete(centerMailDeleteAsk: CenterMailDeleteAsk): CenterMailDeleteAnswer {
        return actorManagerService.callProto(MailActorId(centerMailDeleteAsk.playerId), centerMailDeleteAsk)
            ?: CenterMailDeleteAnswer.getDefaultInstance()
    }

    /*
     功能：转发系统或运维定向发邮件请求至 MailManagerActor。
     */
    suspend fun callMailSendPlayer(centerMailSendPlayerAsk: CenterMailSendPlayerAsk): CenterMailSendPlayerAnswer {
        return actorManagerService.callProto(MailManagerActorId, centerMailSendPlayerAsk)
            ?: CenterMailSendPlayerAnswer.newBuilder().setOk(false).setMessage("邮件服务不可用").build()
    }

    /*
     功能：转发运维发布全服邮件模板请求至 MailManagerActor。
     */
    suspend fun callMailSendGlobal(centerMailSendGlobalAsk: CenterMailSendGlobalAsk): CenterMailSendGlobalAnswer {
        return actorManagerService.callProto(MailManagerActorId, centerMailSendGlobalAsk)
            ?: CenterMailSendGlobalAnswer.newBuilder().setOk(false).setMessage("邮件服务不可用").build()
    }

    /*
     功能：转发运维查询全服邮件模板列表请求至 MailManagerActor。
     */
    suspend fun callMailListGlobal(centerMailListGlobalAsk: CenterMailListGlobalAsk): CenterMailListGlobalAnswer {
        return actorManagerService.callProto(MailManagerActorId, centerMailListGlobalAsk)
            ?: CenterMailListGlobalAnswer.getDefaultInstance()
    }

    /*
     功能：转发运维撤回全服邮件模板请求至 MailManagerActor。
     */
    suspend fun callMailDeleteGlobal(centerMailDeleteGlobalAsk: CenterMailDeleteGlobalAsk): CenterMailDeleteGlobalAnswer {
        return actorManagerService.callProto(MailManagerActorId, centerMailDeleteGlobalAsk)
            ?: CenterMailDeleteGlobalAnswer.newBuilder().setOk(false).setMessage("邮件服务不可用").build()
    }

    /*
     功能：转发 GM 回拨时间前的过期邮件强清理请求至 MailManagerActor。
     */
    suspend fun callMailCleanExpired(centerMailCleanExpiredAsk: CenterMailCleanExpiredAsk): CenterMailCleanExpiredAnswer {
        return actorManagerService.callProto(MailManagerActorId, centerMailCleanExpiredAsk)
            ?: CenterMailCleanExpiredAnswer.getDefaultInstance()
    }

    // ==================== MailManagerActor 邮箱内处理入口 ====================

    /*
     功能：在 MailManagerActor 邮箱内执行启动数据库加载与定时清理调度。
     */
    suspend fun handleMailManagerInit(mailManagerActor: MailManagerActor): MailManagerInitAnswer {
        mailManagerActorManager.handleInitFromDatabase(mailManagerActor)
        return MailManagerInitAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 MailManagerActor 邮箱内响应每小时定时清理触发。
     */
    suspend fun handleMailManagerCleanTick(mailManagerActor: MailManagerActor): MailManagerCleanTickAnswer {
        mailManagerActorManager.handleCleanExpired(mailManagerActor, CenterMailCleanExpiredAsk.getDefaultInstance())
        return MailManagerCleanTickAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 MailManagerActor 邮箱内处理过期邮件清理。
     */
    suspend fun handleMailManagerCleanExpired(
        mailManagerActor: MailManagerActor,
        centerMailCleanExpiredAsk: CenterMailCleanExpiredAsk,
    ): CenterMailCleanExpiredAnswer {
        return mailManagerActorManager.handleCleanExpired(mailManagerActor, centerMailCleanExpiredAsk)
    }

    /*
     功能：在 MailManagerActor 邮箱内处理全服邮件发布。
     */
    suspend fun handleMailManagerSendGlobal(
        mailManagerActor: MailManagerActor,
        centerMailSendGlobalAsk: CenterMailSendGlobalAsk,
    ): CenterMailSendGlobalAnswer {
        return mailManagerActorManager.handleSendGlobal(mailManagerActor, centerMailSendGlobalAsk)
    }

    /*
     功能：在 MailManagerActor 邮箱内处理全服邮件列表查询。
     */
    suspend fun handleMailManagerListGlobal(mailManagerActor: MailManagerActor): CenterMailListGlobalAnswer {
        return mailManagerActorManager.handleListGlobal(mailManagerActor)
    }

    /*
     功能：在 MailManagerActor 邮箱内处理全服邮件撤回。
     */
    suspend fun handleMailManagerDeleteGlobal(
        mailManagerActor: MailManagerActor,
        centerMailDeleteGlobalAsk: CenterMailDeleteGlobalAsk,
    ): CenterMailDeleteGlobalAnswer {
        return mailManagerActorManager.handleDeleteGlobal(mailManagerActor, centerMailDeleteGlobalAsk)
    }

    /*
     功能：在 MailManagerActor 邮箱内处理系统/运维定向发件。
     */
    suspend fun handleMailManagerSendPlayer(
        mailManagerActor: MailManagerActor,
        centerMailSendPlayerAsk: CenterMailSendPlayerAsk,
    ): CenterMailSendPlayerAnswer {
        return mailManagerActorManager.handleSendPlayer(mailManagerActor, centerMailSendPlayerAsk)
    }

    /*
     功能：在 MailManagerActor 邮箱内为玩家拉取邮件列表并携带待合并全服邮件。
     */
    suspend fun handleMailManagerListForPlayer(
        mailManagerActor: MailManagerActor,
        centerMailListAsk: CenterMailListAsk,
    ): CenterMailListAnswer {
        return mailManagerActorManager.handleListForPlayer(mailManagerActor, centerMailListAsk)
    }

    /*
     功能：在 MailManagerActor 邮箱内为玩家查询邮箱红点摘要并携带待合并全服邮件。
     */
    suspend fun handleMailManagerSummaryForPlayer(
        mailManagerActor: MailManagerActor,
        centerMailSummaryAsk: CenterMailSummaryAsk,
    ): CenterMailSummaryAnswer {
        return mailManagerActorManager.handleSummaryForPlayer(mailManagerActor, centerMailSummaryAsk)
    }

    // ==================== MailActor 邮箱内处理入口 ====================

    /*
     功能：在 MailActor 邮箱内处理空闲超时卸载检查。
     */
    fun handleMailActorIdleCheck(
        mailActor: MailActor,
        mailActorIdleCheckAsk: MailActorIdleCheckAsk,
    ): MailActorIdleCheckAnswer {
        mailPlayerBoxManager.handleIdleCheck(mailActor, mailActorIdleCheckAsk)
        return MailActorIdleCheckAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 MailActor 邮箱内剔除已过期邮件。
     */
    fun handleMailActorEvictExpired(
        mailActor: MailActor,
        mailActorEvictExpiredAsk: MailActorEvictExpiredAsk,
    ): MailActorEvictExpiredAnswer {
        mailPlayerBoxManager.handleEvictExpired(mailActor, mailActorEvictExpiredAsk.cutoffMillis)
        return MailActorEvictExpiredAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 MailActor 邮箱内投递一封新个人邮件。
     */
    suspend fun handleMailActorDeliver(
        mailActor: MailActor,
        mailActorDeliverAsk: MailActorDeliverAsk,
    ): MailActorDeliverAnswer {
        return mailPlayerBoxManager.handleDeliverMail(mailActor, mailActorDeliverAsk)
    }

    /*
     功能：在 MailActor 邮箱内合并新增全服邮件并返回个人列表。
     */
    suspend fun handleMailActorListWithGlobals(
        mailActor: MailActor,
        mailActorListWithGlobalsAsk: MailActorListWithGlobalsAsk,
    ): MailActorListWithGlobalsAnswer {
        return mailPlayerBoxManager.handleListWithGlobals(mailActor, mailActorListWithGlobalsAsk)
    }

    /*
     功能：在 MailActor 邮箱内合并新增全服邮件并返回红点摘要。
     */
    suspend fun handleMailActorSummaryWithGlobals(
        mailActor: MailActor,
        mailActorSummaryWithGlobalsAsk: MailActorSummaryWithGlobalsAsk,
    ): MailActorSummaryWithGlobalsAnswer {
        return mailPlayerBoxManager.handleSummaryWithGlobals(mailActor, mailActorSummaryWithGlobalsAsk)
    }

    /*
     功能：在 MailActor 邮箱内处理标记已读。
     */
    suspend fun handleMailActorRead(
        mailActor: MailActor,
        centerMailReadAsk: CenterMailReadAsk,
    ): CenterMailReadAnswer {
        val mailReadResp = mailPlayerBoxManager.handleRead(mailActor, centerMailReadAsk.request)
        return CenterMailReadAnswer.newBuilder().setResponse(mailReadResp).build()
    }

    /*
     功能：在 MailActor 邮箱内处理锁定/解锁切换。
     */
    suspend fun handleMailActorLock(
        mailActor: MailActor,
        centerMailLockAsk: CenterMailLockAsk,
    ): CenterMailLockAnswer {
        val mailLockResp = mailPlayerBoxManager.handleLock(mailActor, centerMailLockAsk.request)
        return CenterMailLockAnswer.newBuilder().setResponse(mailLockResp).build()
    }

    /*
     功能：在 MailActor 邮箱内处理收藏/取消收藏切换。
     */
    suspend fun handleMailActorMark(
        mailActor: MailActor,
        centerMailMarkAsk: CenterMailMarkAsk,
    ): CenterMailMarkAnswer {
        val mailMarkResp = mailPlayerBoxManager.handleMark(mailActor, centerMailMarkAsk.request)
        return CenterMailMarkAnswer.newBuilder().setResponse(mailMarkResp).build()
    }

    /*
     功能：在 MailActor 邮箱内处理单封或一键领奖。
     */
    suspend fun handleMailActorClaim(
        mailActor: MailActor,
        centerMailClaimAsk: CenterMailClaimAsk,
    ): CenterMailClaimAnswer {
        val mailClaimResp = mailPlayerBoxManager.handleClaim(mailActor, centerMailClaimAsk.request)
        return CenterMailClaimAnswer.newBuilder().setResponse(mailClaimResp).build()
    }

    /*
     功能：在 MailActor 邮箱内处理单删或一键删除邮件。
     */
    suspend fun handleMailActorDelete(
        mailActor: MailActor,
        centerMailDeleteAsk: CenterMailDeleteAsk,
    ): CenterMailDeleteAnswer {
        val mailDeleteResp = mailPlayerBoxManager.handleDelete(mailActor, centerMailDeleteAsk.request)
        return CenterMailDeleteAnswer.newBuilder().setResponse(mailDeleteResp).build()
    }
}
