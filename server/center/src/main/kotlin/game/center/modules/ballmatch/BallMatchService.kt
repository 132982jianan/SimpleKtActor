package game.center.modules.ballmatch

import game.center.modules.ballmatch.actor.BallMatchActor
import game.center.modules.ballmatch.actor.BallMatchActorId
import game.center.modules.ballmatch.manager.BallMatchActorManager
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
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
    suspend fun callBallMatchActorTierStats(ask: CenterBallTierStatsAsk): CenterBallTierStatsAnswer {
        return actorManagerService.callProto(BallMatchActorId, ask)
            ?: CenterBallTierStatsAnswer.getDefaultInstance()
    }

    /*
     功能：加入球球指定场次匹配队列。
     */
    suspend fun callBallMatchActorJoinMatch(ask: CenterBallMatchStartAsk): CenterBallMatchStartAnswer {
        return actorManagerService.callProto(BallMatchActorId, ask)
            ?: CenterBallMatchStartAnswer.getDefaultInstance()
    }

    /*
     功能：取消球球匹配并确认是否移出队列。
     */
    suspend fun callBallMatchActorCancelMatch(ask: CenterBallMatchCancelAsk): CenterBallMatchCancelAnswer {
        return actorManagerService.callProto(BallMatchActorId, ask)
            ?: CenterBallMatchCancelAnswer.newBuilder().setRemoved(false).build()
    }

    /*
     功能：在 BallMatchActor 邮箱内确保状态已初始化。
     */
    fun ensureBallMatchState(actor: BallMatchActor, spawning: Boolean) {
        manager.ensureState(actor, spawning)
    }

    /*
     功能：在 BallMatchActor 邮箱内查询各场次排队与在玩人数。
     */
    suspend fun handleBallMatchTierStats(actor: BallMatchActor): CenterBallTierStatsAnswer {
        return manager.handleTierStats(actor)
    }

    /*
     功能：在 BallMatchActor 邮箱内处理玩家加入球球匹配队列。
     */
    suspend fun handleBallMatchJoin(actor: BallMatchActor, ask: CenterBallMatchStartAsk): CenterBallMatchStartAnswer {
        return manager.handleJoinMatch(actor, ask)
    }

    /*
     功能：在 BallMatchActor 邮箱内处理玩家取消球球匹配。
     */
    fun handleBallMatchCancel(actor: BallMatchActor, ask: CenterBallMatchCancelAsk): CenterBallMatchCancelAnswer {
        return manager.handleCancelMatch(actor, ask)
    }

    /*
     功能：在 BallMatchActor 邮箱内处理开房短倒计时触发事件。
     */
    suspend fun handleBallMatchCountdown(actor: BallMatchActor, ask: BallMatchCountdownAsk) {
        manager.handleCountdownFire(actor, ask)
    }
}
