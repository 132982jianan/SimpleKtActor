package game.center.modules.actorHandler

import game.center.modules.mail.MailService
import game.center.modules.mail.actor.MailManagerActorId
import game.center.modules.mail.actor.MailManagerActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.ActorAnswer
import game.rpc.proto.CenterMailCleanExpiredAnswer
import game.rpc.proto.CenterMailCleanExpiredAsk
import game.rpc.proto.CenterMailDeleteGlobalAnswer
import game.rpc.proto.CenterMailDeleteGlobalAsk
import game.rpc.proto.CenterMailListAnswer
import game.rpc.proto.CenterMailListAsk
import game.rpc.proto.CenterMailListGlobalAnswer
import game.rpc.proto.CenterMailListGlobalAsk
import game.rpc.proto.CenterMailSendGlobalAnswer
import game.rpc.proto.CenterMailSendGlobalAsk
import game.rpc.proto.CenterMailSendPlayerAnswer
import game.rpc.proto.CenterMailSendPlayerAsk
import game.rpc.proto.CenterMailSummaryAnswer
import game.rpc.proto.CenterMailSummaryAsk
import game.rpc.proto.MailManagerCleanTickAsk
import game.rpc.proto.MailManagerInitAsk

/*
 功能：MailManagerActor 的消息注册入口。
 */
class MailManagerActorHandler : IActorHandler {
    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<MailManagerActorId, MailManagerActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.MailManagerActor）为玩家拉取个人收件箱列表并自动合并新增全服邮件模板。
            protoRequestSpawn<CenterMailListAsk, CenterMailListAnswer> { actor, spawning ->
                mailService.ensureMailManagerState(actor, spawning)
                mailService.handleMailManagerListForPlayer(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.MailManagerActor）为登录玩家合并新增全服邮件并返回邮箱红点摘要。
            protoRequestSpawn<CenterMailSummaryAsk, CenterMailSummaryAnswer> { actor, spawning ->
                mailService.ensureMailManagerState(actor, spawning)
                mailService.handleMailManagerSummaryForPlayer(actor, this)
            }

            /*******************非玩家请求*******************/

            //功能：（CenterStart.start -> Center.MailManagerActor）启动时从 MongoDB 加载活跃全服邮件模板并启动定期清理。
            protoRequestSpawn<MailManagerInitAsk, ActorAnswer> { actor, spawning ->
                mailService.handleMailManagerInit(actor, spawning)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Center.MailManagerActorManager 定时器 -> Center.MailManagerActor）每小时定期清理已过期的个人与全服邮件。
            protoRequest<MailManagerCleanTickAsk, ActorAnswer> { actor ->
                mailService.handleMailManagerCleanExpired(actor, CenterMailCleanExpiredAsk.getDefaultInstance())
                ActorAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.PlayerActor / Room.BallRoomActor / Insight -> Center.MailManagerActor）定向向指定玩家列表发送系统或运维邮件。
            protoRequestSpawn<CenterMailSendPlayerAsk, CenterMailSendPlayerAnswer> { actor, spawning ->
                mailService.ensureMailManagerState(actor, spawning)
                mailService.handleMailManagerSendPlayer(this)
            }

            //功能：（Insight -> Center.MailManagerActor）发布全服邮件模板并广播在线红点提示。
            protoRequestSpawn<CenterMailSendGlobalAsk, CenterMailSendGlobalAnswer> { actor, spawning ->
                mailService.ensureMailManagerState(actor, spawning)
                mailService.handleMailManagerSendGlobal(actor, this)
            }

            //功能：（Insight -> Center.MailManagerActor）查询当前所有有效全服邮件模板列表。
            protoRequestSpawn<CenterMailListGlobalAsk, CenterMailListGlobalAnswer> { actor, spawning ->
                mailService.ensureMailManagerState(actor, spawning)
                mailService.handleMailManagerListGlobal(actor)
            }

            //功能：（Insight -> Center.MailManagerActor）撤回指定全服邮件模板。
            protoRequestSpawn<CenterMailDeleteGlobalAsk, CenterMailDeleteGlobalAnswer> { actor, spawning ->
                mailService.ensureMailManagerState(actor, spawning)
                mailService.handleMailManagerDeleteGlobal(actor, this)
            }

            //功能：（Common.MailArchiveService -> Center.MailManagerActor）GM 重置时钟前按旧逻辑时间清理过期邮件防复活。
            protoRequestSpawn<CenterMailCleanExpiredAsk, CenterMailCleanExpiredAnswer> { actor, spawning ->
                mailService.ensureMailManagerState(actor, spawning)
                mailService.handleMailManagerCleanExpired(actor, this)
            }
        }
    }
}
