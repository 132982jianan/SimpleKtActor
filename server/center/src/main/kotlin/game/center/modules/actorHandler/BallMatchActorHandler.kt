package game.center.modules.actorHandler

import game.center.modules.ballmatch.BallMatchService
import game.center.modules.ballmatch.actor.BallMatchActorId
import game.center.modules.ballmatch.actor.BallMatchActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.ActorAnswer
import game.rpc.proto.BallMatchCountdownAsk
import game.rpc.proto.CenterBallMatchCancelAnswer
import game.rpc.proto.CenterBallMatchCancelAsk
import game.rpc.proto.CenterBallMatchStartAnswer
import game.rpc.proto.CenterBallMatchStartAsk
import game.rpc.proto.CenterBallTierStatsAnswer
import game.rpc.proto.CenterBallTierStatsAsk

/*
 功能：BallMatchActor 的消息注册入口。
 */
class BallMatchActorHandler : IActorHandler {
    private val ballMatchService: BallMatchService
        get() = SingletonFactory.getInst(BallMatchService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<BallMatchActorId, BallMatchActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.BallMatchActor）查询各球球场次当前排队人数与在玩人数。
            protoRequestSpawn<CenterBallTierStatsAsk, CenterBallTierStatsAnswer> { actor, spawning ->
                ballMatchService.ensureBallMatchState(actor, spawning)
                ballMatchService.handleBallMatchTierStats(actor)
            }

            //功能：（Game.PlayerActor -> Center.BallMatchActor）加入指定场次球球匹配队列。
            protoRequestSpawn<CenterBallMatchStartAsk, CenterBallMatchStartAnswer> { actor, spawning ->
                ballMatchService.ensureBallMatchState(actor, spawning)
                ballMatchService.handleBallMatchJoin(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.BallMatchActor）取消球球匹配队列并返回退费确认。
            protoRequestSpawn<CenterBallMatchCancelAsk, CenterBallMatchCancelAnswer> { actor, spawning ->
                ballMatchService.ensureBallMatchState(actor, spawning)
                ballMatchService.handleBallMatchCancel(actor, this)
            }

            /*******************非玩家请求*******************/

            //功能：（Center.BallMatchActorManager 倒计时调度 -> Center.BallMatchActor）最短等待倒计时到点补 AI 开房。
            protoRequest<BallMatchCountdownAsk, ActorAnswer> { actor ->
                ballMatchService.handleBallMatchCountdown(actor, this)
                ActorAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
