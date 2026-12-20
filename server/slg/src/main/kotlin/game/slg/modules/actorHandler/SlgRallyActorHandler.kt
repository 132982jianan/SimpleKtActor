package game.slg.modules.actorHandler

import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.SlgJoinRallyAnswer
import game.rpc.proto.SlgJoinRallyAsk
import game.rpc.proto.SlgRallyCancelAnswer
import game.rpc.proto.SlgRallyCancelAsk
import game.rpc.proto.SlgRallyMemberArrivedAnswer
import game.rpc.proto.SlgRallyMemberArrivedAsk
import game.rpc.proto.SlgRallyTickAnswer
import game.rpc.proto.SlgRallyTickAsk
import game.slg.modules.rally.SlgRallyService
import game.slg.modules.rally.actor.SlgRallyActorId
import game.slg.modules.rally.actor.SlgRallyActorState

/*
 功能：SLG 联盟集结 SlgRallyActor 的消息注册入口。
 */
class SlgRallyActorHandler : IActorHandler {
    private val slgRallyService: SlgRallyService
        get() = SingletonFactory.getInst(SlgRallyService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<SlgRallyActorId, SlgRallyActorState> {
            // 功能：（SlgWorldCoord -> SlgRallyActor）成员加入集结串行仲裁。
            protoRequest<SlgJoinRallyAsk, SlgJoinRallyAnswer> { actor ->
                slgRallyService.handleJoinRallyInActor(actor, this)
            }

            // 功能：（SlgRegionActor -> SlgRallyActor）成员汇合部队抵达队长主城。
            protoRequest<SlgRallyMemberArrivedAsk, SlgRallyMemberArrivedAnswer> { actor ->
                slgRallyService.handleMemberArrived(actor, this)
                SlgRallyMemberArrivedAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgRallyManager 定时器 -> SlgRallyActor）集结倒计时到点发车或初始 Spawn。
            protoRequestSpawn<SlgRallyTickAsk, SlgRallyTickAnswer> { actor ->
                slgRallyService.handleLaunchTick(actor, this)
                SlgRallyTickAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgStart.stop / 队长取消 -> SlgRallyActor）解散集结。
            protoRequest<SlgRallyCancelAsk, SlgRallyCancelAnswer> { actor ->
                slgRallyService.handleCancel(actor, this)
                SlgRallyCancelAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
