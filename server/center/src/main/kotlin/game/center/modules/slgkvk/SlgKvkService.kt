package game.center.modules.slgkvk

import game.center.modules.slgkvk.actor.SlgKvkSupervisorActor
import game.center.modules.slgkvk.actor.SlgKvkSupervisorActorId
import game.center.modules.slgkvk.manager.SlgKvkSupervisorManager
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterSlgKvkAdminAdvanceAnswer
import game.rpc.proto.CenterSlgKvkAdminAdvanceAsk
import game.rpc.proto.CenterSlgKvkGetInfoAnswer
import game.rpc.proto.CenterSlgKvkGetInfoAsk
import game.rpc.proto.CenterSlgKvkReportScoreAnswer
import game.rpc.proto.CenterSlgKvkReportScoreAsk
import game.rpc.proto.SlgKvkSupervisorTickAnswer

/*
 功能：Center 跨服 KvK 赛季编排领域唯一对外入口。
 */
object SlgKvkService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val slgKvkSupervisorManager: SlgKvkSupervisorManager
        get() = SingletonFactory.getInst(SlgKvkSupervisorManager::class.java)

    /*
     功能：Center 启动时初始化 KvK Supervisor Actor 并加载赛季持久化状态。
     */
    suspend fun callInitFromDatabase() {
        actorManagerService.callProto<SlgKvkSupervisorActorId, CenterSlgKvkGetInfoAsk, CenterSlgKvkGetInfoAnswer>(
            SlgKvkSupervisorActorId,
            CenterSlgKvkGetInfoAsk.newBuilder().setPlayerId(0L).setSectorId(1).build(),
        )
    }

    /*
     功能：在 SlgKvkSupervisorActor 邮箱内执行定时推进巡检。
     */
    suspend fun handleTick(actor: SlgKvkSupervisorActor): SlgKvkSupervisorTickAnswer {
        slgKvkSupervisorManager.handleTick(actor)
        return SlgKvkSupervisorTickAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 SlgKvkSupervisorActor 邮箱内查询当前赛程与积分。
     */
    suspend fun handleGetInfo(
        actor: SlgKvkSupervisorActor,
        ask: CenterSlgKvkGetInfoAsk,
    ): CenterSlgKvkGetInfoAnswer {
        return slgKvkSupervisorManager.handleGetInfo(actor, ask)
    }

    /*
     功能：在 SlgKvkSupervisorActor 邮箱内累计跨服战场击杀与王座积分。
     */
    suspend fun handleReportScore(
        actor: SlgKvkSupervisorActor,
        ask: CenterSlgKvkReportScoreAsk,
    ): CenterSlgKvkReportScoreAnswer {
        return slgKvkSupervisorManager.handleReportScore(actor, ask)
    }

    /*
     功能：在 SlgKvkSupervisorActor 邮箱内执行运维手动推进赛程阶段。
     */
    suspend fun handleAdminAdvancePhase(
        actor: SlgKvkSupervisorActor,
        ask: CenterSlgKvkAdminAdvanceAsk,
    ): CenterSlgKvkAdminAdvanceAnswer {
        return slgKvkSupervisorManager.handleAdminAdvancePhase(actor, ask)
    }

    /*
     功能：对外查询跨服 KvK 赛程信息。
     */
    suspend fun callGetInfo(ask: CenterSlgKvkGetInfoAsk): CenterSlgKvkGetInfoAnswer {
        return actorManagerService.callProto(SlgKvkSupervisorActorId, ask)
            ?: CenterSlgKvkGetInfoAnswer.getDefaultInstance()
    }

    /*
     功能：对外上报跨服 KvK 积分。
     */
    suspend fun callReportScore(ask: CenterSlgKvkReportScoreAsk): CenterSlgKvkReportScoreAnswer {
        return actorManagerService.callProto(SlgKvkSupervisorActorId, ask)
            ?: CenterSlgKvkReportScoreAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：对外触发运维阶段推进。
     */
    suspend fun callAdminAdvancePhase(ask: CenterSlgKvkAdminAdvanceAsk): CenterSlgKvkAdminAdvanceAnswer {
        return actorManagerService.callProto(SlgKvkSupervisorActorId, ask)
            ?: CenterSlgKvkAdminAdvanceAnswer.newBuilder().setOk(false).setMessage("KvK 服务暂不可用").build()
    }
}
