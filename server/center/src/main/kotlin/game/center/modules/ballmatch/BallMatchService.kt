package game.center.modules.ballmatch

import game.center.modules.ballmatch.actor.BallMatchActor
import game.center.modules.ballmatch.actor.BallMatchActorId
import game.center.modules.ballmatch.manager.BallMatchActorManager
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.BallMatchCountdownAnswer
import game.rpc.proto.BallMatchCountdownAsk
import game.rpc.proto.CenterBallMatchCancelAnswer
import game.rpc.proto.CenterBallMatchCancelAsk
import game.rpc.proto.CenterBallMatchStartAnswer
import game.rpc.proto.CenterBallMatchStartAsk
import game.rpc.proto.CenterBallTierStatsAnswer
import game.rpc.proto.CenterBallTierStatsAsk

/*
 功能：球球大作战匹配领域唯一对外入口。
 */
object BallMatchService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val manager: BallMatchActorManager
        get() = SingletonFactory.getInst(BallMatchActorManager::class.java)

    /*
     功能：查询球球各场次实时排队与在玩人数。
     */
    suspend fun callBallMatchActorTierStats(centerBallTierStatsAsk: CenterBallTierStatsAsk): CenterBallTierStatsAnswer {
        return actorManagerService.callProto(BallMatchActorId, centerBallTierStatsAsk)
            ?: CenterBallTierStatsAnswer.getDefaultInstance()
    }

    /*
     功能：加入球球指定场次匹配队列。
     */
    suspend fun callBallMatchActorJoinMatch(centerBallMatchStartAsk: CenterBallMatchStartAsk): CenterBallMatchStartAnswer {
        return actorManagerService.callProto(BallMatchActorId, centerBallMatchStartAsk)
            ?: CenterBallMatchStartAnswer.getDefaultInstance()
    }

    /*
     功能：取消球球匹配并确认是否移出队列。
     */
    suspend fun callBallMatchActorCancelMatch(
        centerBallMatchCancelAsk: CenterBallMatchCancelAsk,
    ): CenterBallMatchCancelAnswer {
        return actorManagerService.callProto(BallMatchActorId, centerBallMatchCancelAsk)
            ?: CenterBallMatchCancelAnswer.newBuilder().setRemoved(false).build()
    }

    /*
     功能：在 BallMatchActor 邮箱内查询各场次排队与在玩人数。
     */
    suspend fun handleBallMatchTierStats(ballMatchActor: BallMatchActor): CenterBallTierStatsAnswer {
        return manager.handleTierStats(ballMatchActor)
    }

    /*
     功能：在 BallMatchActor 邮箱内处理玩家加入球球匹配队列。
     */
    suspend fun handleBallMatchJoin(
        ballMatchActor: BallMatchActor,
        centerBallMatchStartAsk: CenterBallMatchStartAsk,
    ): CenterBallMatchStartAnswer {
        return manager.handleJoinMatch(ballMatchActor, centerBallMatchStartAsk)
    }

    /*
     功能：在 BallMatchActor 邮箱内处理玩家取消球球匹配。
     */
    fun handleBallMatchCancel(
        ballMatchActor: BallMatchActor,
        centerBallMatchCancelAsk: CenterBallMatchCancelAsk,
    ): CenterBallMatchCancelAnswer {
        return manager.handleCancelMatch(ballMatchActor, centerBallMatchCancelAsk)
    }

    /*
     功能：在 BallMatchActor 邮箱内处理开房短倒计时触发事件。
     */
    suspend fun handleBallMatchCountdown(
        ballMatchActor: BallMatchActor,
        ballMatchCountdownAsk: BallMatchCountdownAsk,
    ): BallMatchCountdownAnswer {
        manager.handleCountdownFire(ballMatchActor, ballMatchCountdownAsk)
        return BallMatchCountdownAnswer.newBuilder().setOk(true).build()
    }
}
