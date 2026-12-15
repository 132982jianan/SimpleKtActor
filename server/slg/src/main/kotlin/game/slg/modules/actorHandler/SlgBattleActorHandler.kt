package game.slg.modules.actorHandler

import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.ActorAnswer
import game.rpc.proto.SlgBattleCommandAsk
import game.rpc.proto.SlgBattleJoinAsk
import game.rpc.proto.SlgBattleShutdownAsk
import game.rpc.proto.SlgBattleTickAsk
import game.slg.modules.battle.SlgBattleService
import game.slg.modules.battle.actor.SlgBattleActorId
import game.slg.modules.battle.actor.SlgBattleActorState

/*
 功能：SLG 实时战斗 SlgBattleActor 的消息注册入口。
 */
class SlgBattleActorHandler : IActorHandler {
    private val slgBattleService: SlgBattleService
        get() = SingletonFactory.getInst(SlgBattleService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<SlgBattleActorId, SlgBattleActorState> {
            // 功能：（SlgBattleTickManager 定时器 -> SlgBattleActor）执行 500ms 空间步进与 1Hz 战斗结算拍。
            protoRequestSpawn<SlgBattleTickAsk, ActorAnswer> { actor, _ ->
                slgBattleService.handleBattleTick(actor, this)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgRegionActor -> SlgBattleActor）新部队中途动态加入进行中的战斗。
            protoRequest<SlgBattleJoinAsk, ActorAnswer> { actor ->
                slgBattleService.handleBattleJoin(actor, this)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgRegionActor -> SlgBattleActor）战中实时操控指令（切目标/拉扯走位/脱战撤军）。
            protoRequest<SlgBattleCommandAsk, ActorAnswer> { actor ->
                slgBattleService.handleBattleCommand(actor, this)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgStart.stop -> SlgBattleActor）停服时安全休战并回写残兵。
            protoRequest<SlgBattleShutdownAsk, ActorAnswer> { actor ->
                slgBattleService.handleBattleShutdown(actor, this)
                ActorAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
