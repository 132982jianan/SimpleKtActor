package game.center.modules.actorHandler

import game.center.modules.slgkvk.SlgKvkService
import game.center.modules.slgkvk.actor.SlgKvkSupervisorActorId
import game.center.modules.slgkvk.actor.SlgKvkSupervisorActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.ActorAnswer
import game.rpc.proto.CenterSlgKvkAdminAdvanceAnswer
import game.rpc.proto.CenterSlgKvkAdminAdvanceAsk
import game.rpc.proto.CenterSlgKvkGetInfoAnswer
import game.rpc.proto.CenterSlgKvkGetInfoAsk
import game.rpc.proto.CenterSlgKvkReportScoreAnswer
import game.rpc.proto.CenterSlgKvkReportScoreAsk
import game.rpc.proto.SlgKvkSupervisorTickAsk

/*
 功能：SlgKvkSupervisorActor 的消息注册入口。
 */
class SlgKvkSupervisorActorHandler : IActorHandler {
    private val slgKvkService: SlgKvkService
        get() = SingletonFactory.getInst(SlgKvkService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<SlgKvkSupervisorActorId, SlgKvkSupervisorActorState> {

            /*******************非玩家请求*******************/

            //功能：（Game.SlgKvkProxyManager / Center.CenterStart -> Center.SlgKvkSupervisorActor）查询跨服 KvK 赛程阶段与三域阵营积分。
            protoRequestSpawn<CenterSlgKvkGetInfoAsk, CenterSlgKvkGetInfoAnswer> { actor, spawning ->
                slgKvkService.handleGetInfo(actor, this, spawning)
            }

            //功能：（Slg.SlgBattleActor / Slg.SlgWorldCoordActor -> Center.SlgKvkSupervisorActor）累加跨服战场击杀与王座占领积分。
            protoRequestSpawn<CenterSlgKvkReportScoreAsk, CenterSlgKvkReportScoreAnswer> { actor, spawning ->
                slgKvkService.handleReportScore(actor, this, spawning)
            }

            //功能：（Insight.SlgKvkPhaseController -> Center.SlgKvkSupervisorActor）运维手动推进或切换跨服 KvK 赛季阶段。
            protoRequestSpawn<CenterSlgKvkAdminAdvanceAsk, CenterSlgKvkAdminAdvanceAnswer> { actor, spawning ->
                slgKvkService.handleAdminAdvancePhase(actor, this, spawning)
            }

            //功能：（Center.SlgKvkSupervisorManager -> Center.SlgKvkSupervisorActor）按分布式时钟周期巡检并自动推进 KvK 阶段。
            protoRequest<SlgKvkSupervisorTickAsk, ActorAnswer> { actor ->
                slgKvkService.handleTick(actor)
                ActorAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
