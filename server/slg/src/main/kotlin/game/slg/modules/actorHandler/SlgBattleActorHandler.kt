package game.slg.modules.actorHandler

import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.SlgBattleCommandAnswer
import game.rpc.proto.SlgBattleCommandAsk
import game.rpc.proto.SlgBattleJoinAnswer
import game.rpc.proto.SlgBattleJoinAsk
import game.rpc.proto.SlgBattleShutdownAnswer
import game.rpc.proto.SlgBattleShutdownAsk
import game.rpc.proto.SlgBattleTickAnswer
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
            protoRequestSpawn<SlgBattleTickAsk, SlgBattleTickAnswer> { actor ->
                slgBattleService.handleBattleTick(actor, this)
                SlgBattleTickAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgRegionActor -> SlgBattleActor）新部队中途动态加入进行中的战斗。
            protoRequest<SlgBattleJoinAsk, SlgBattleJoinAnswer> { actor ->
                slgBattleService.handleBattleJoin(actor, this)
                SlgBattleJoinAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgRegionActor -> SlgBattleActor）战中实时操控指令（切目标/拉扯走位/脱战撤军）。
            protoRequest<SlgBattleCommandAsk, SlgBattleCommandAnswer> { actor ->
                slgBattleService.handleBattleCommand(actor, this)
                SlgBattleCommandAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgStart.stop -> SlgBattleActor）停服时安全休战并回写残兵。
            protoRequest<SlgBattleShutdownAsk, SlgBattleShutdownAnswer> { actor ->
                slgBattleService.handleBattleShutdown(actor, this)
                SlgBattleShutdownAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
