package game.center.modules.actorHandler

import game.center.modules.mail.MailService
import game.center.modules.mail.actor.MailActorId
import game.center.modules.mail.actor.MailActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.ActorAnswer
import game.rpc.proto.CenterMailClaimAnswer
import game.rpc.proto.CenterMailClaimAsk
import game.rpc.proto.CenterMailDeleteAnswer
import game.rpc.proto.CenterMailDeleteAsk
import game.rpc.proto.CenterMailListAnswer
import game.rpc.proto.CenterMailLockAnswer
import game.rpc.proto.CenterMailLockAsk
import game.rpc.proto.CenterMailMarkAnswer
import game.rpc.proto.CenterMailMarkAsk
import game.rpc.proto.CenterMailReadAnswer
import game.rpc.proto.CenterMailReadAsk
import game.rpc.proto.CenterMailSummaryAnswer
import game.rpc.proto.MailActorDeliverAnswer
import game.rpc.proto.MailActorDeliverAsk
import game.rpc.proto.MailActorEvictExpiredAsk
import game.rpc.proto.MailActorIdleCheckAsk
import game.rpc.proto.MailActorListWithGlobalsAsk
import game.rpc.proto.MailActorSummaryWithGlobalsAsk

/*
 功能：单玩家个人邮箱 MailActor 的消息注册入口。
 */
class MailActorHandler : IActorHandler {
    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<MailActorId, MailActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.MailActor）标记指定个人邮件已读。
            protoRequestSpawn<CenterMailReadAsk, CenterMailReadAnswer> { actor, spawning ->
                mailService.ensureMailBoxLoaded(actor, spawning)
                val response = mailService.handleMailActorRead(actor, request)
                CenterMailReadAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.MailActor）切换指定个人邮件锁定/解锁状态。
            protoRequestSpawn<CenterMailLockAsk, CenterMailLockAnswer> { actor, spawning ->
                mailService.ensureMailBoxLoaded(actor, spawning)
                val response = mailService.handleMailActorLock(actor, request)
                CenterMailLockAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.MailActor）切换指定个人邮件收藏星标状态。
            protoRequestSpawn<CenterMailMarkAsk, CenterMailMarkAnswer> { actor, spawning ->
                mailService.ensureMailBoxLoaded(actor, spawning)
                val response = mailService.handleMailActorMark(actor, request)
                CenterMailMarkAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.MailActor）串行校验并标领单封或一键领取全部邮件附件。
            protoRequestSpawn<CenterMailClaimAsk, CenterMailClaimAnswer> { actor, spawning ->
                mailService.ensureMailBoxLoaded(actor, spawning)
                val response = mailService.handleMailActorClaim(actor, request)
                CenterMailClaimAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.MailActor）单删或一键删除已读已领未锁定邮件。
            protoRequestSpawn<CenterMailDeleteAsk, CenterMailDeleteAnswer> { actor, spawning ->
                mailService.ensureMailBoxLoaded(actor, spawning)
                val response = mailService.handleMailActorDelete(actor, request)
                CenterMailDeleteAnswer.newBuilder().setResponse(response).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Center.MailManagerActor -> Center.MailActor）合并新增全服邮件模板并返回个人邮件列表。
            protoRequestSpawn<MailActorListWithGlobalsAsk, CenterMailListAnswer> { actor, spawning ->
                mailService.ensureMailBoxLoaded(actor, spawning)
                mailService.handleMailActorListWithGlobals(actor, this)
            }

            //功能：（Center.MailManagerActor -> Center.MailActor）合并新增全服邮件模板并返回登录红点摘要。
            protoRequestSpawn<MailActorSummaryWithGlobalsAsk, CenterMailSummaryAnswer> { actor, spawning ->
                mailService.ensureMailBoxLoaded(actor, spawning)
                mailService.handleMailActorSummaryWithGlobals(actor, this)
            }

            //功能：（Center.MailManagerActor -> Center.MailActor）投递一封新个人邮件并执行 100 封容量淘汰。
            protoRequestSpawn<MailActorDeliverAsk, MailActorDeliverAnswer> { actor, spawning ->
                mailService.ensureMailBoxLoaded(actor, spawning)
                mailService.handleMailActorDeliver(actor, this)
            }

            //功能：（Center.MailPlayerBoxManager 定时器 -> Center.MailActor）空闲 10 分钟无访问自动关闭卸载释放内存。
            protoRequest<MailActorIdleCheckAsk, ActorAnswer> { actor ->
                mailService.handleMailActorIdleCheck(actor, this)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Center.MailManagerActor -> Center.MailActor）收到过期清理广播时同步移除内存中已过期邮件。
            protoRequest<MailActorEvictExpiredAsk, ActorAnswer> { actor ->
                mailService.handleMailActorEvictExpired(actor, cutoffMillis)
                ActorAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
