package game.center.modules.actorHandler

import game.center.modules.mobamatch.actor.MobaMatchActor
import game.center.modules.mobamatch.MobaMatchService
import game.center.modules.mobamatch.actor.MobaMatchActorId
import game.center.modules.mobamatch.actor.MobaMatchActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.ActorAnswer
import game.rpc.proto.CenterMobaMatchCancelAnswer
import game.rpc.proto.CenterMobaMatchCancelAsk
import game.rpc.proto.CenterMobaMatchStartAnswer
import game.rpc.proto.CenterMobaMatchStartAsk
import game.rpc.proto.CenterMobaModeStatsAnswer
import game.rpc.proto.CenterMobaModeStatsAsk
import game.rpc.proto.MobaMatchFillCheckAsk

/*
 功能：Center MobaMatchActor 的消息注册入口。
 */
class MobaMatchActorHandler : IActorHandler {
    private val mobaMatchService: MobaMatchService
        get() = SingletonFactory.getInst(MobaMatchService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<MobaMatchActorId, MobaMatchActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor 转发）查询 5v5 真人公共匹配队列当前排队人数。
            protoRequestSpawn<CenterMobaModeStatsAsk, CenterMobaModeStatsAnswer> { actor, spawning ->
                mobaMatchService.handleMobaMatchModeStats(actor, spawning)
            }

            //功能：（Game.PlayerActor 转发）校验五玩法互斥后加入 5v5 真人公共匹配队列，满员自动建房。
            protoRequestSpawn<CenterMobaMatchStartAsk, CenterMobaMatchStartAnswer> { actor, spawning ->
                mobaMatchService.handleMobaMatchStart(actor, this, spawning)
            }

            //功能：（Game.PlayerActor 转发）取消 5v5 真人公共匹配并确认是否退还入场豆。
            protoRequestSpawn<CenterMobaMatchCancelAsk, CenterMobaMatchCancelAnswer> { actor, spawning ->
                mobaMatchService.handleMobaMatchCancel(actor, this, spawning)
            }

            /*******************非玩家请求*******************/

            //功能：（Center.MobaMatchActorManager -> Center.MobaMatchActor）检测配置化超时补 AI 开关触发。
            protoRequestSpawn<MobaMatchFillCheckAsk, ActorAnswer> { actor, spawning ->
                mobaMatchService.handleMobaMatchFillCheck(actor, checkSeq, spawning)
                ActorAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
