package game.center.modules.ddzmatch

import game.center.modules.ddzmatch.actor.DdzMatchActor
import game.center.modules.ddzmatch.manager.DdzMatchActorManager
import game.center.modules.ddzmatch.actor.DdzMatchActorId
import game.center.modules.ddzmatch.actor.DdzMatchActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterCancelDdzMatchAnswer
import game.rpc.proto.CenterCancelDdzMatchAsk
import game.rpc.proto.CenterDdzQueueStatsAnswer
import game.rpc.proto.CenterDdzQueueStatsAsk
import game.rpc.proto.CenterJoinDdzMatchAnswer
import game.rpc.proto.CenterJoinDdzMatchAsk

/*
 功能：Center 斗地主多场次匹配领域的唯一对外服务入口。
 */
object DdzMatchService : IService {
    private val ddzMatchActorManager: DdzMatchActorManager
        get() = SingletonFactory.getInst(DdzMatchActorManager::class.java)

    /*
     功能：向 DdzMatchActor 投递查询各斗地主场次排队人数的请求。
     */
    suspend fun callDdzMatchActorQueueStats(centerDdzQueueStatsAsk: CenterDdzQueueStatsAsk): CenterDdzQueueStatsAnswer {
        return ddzMatchActorManager.callDdzMatchActorQueueStats(centerDdzQueueStatsAsk)
    }

    /*
     功能：向 DdzMatchActor 投递加入指定斗地主场次 3 人队列的请求。
     */
    suspend fun callDdzMatchActorJoinMatch(centerJoinDdzMatchAsk: CenterJoinDdzMatchAsk): CenterJoinDdzMatchAnswer {
        return ddzMatchActorManager.callDdzMatchActorJoinMatch(centerJoinDdzMatchAsk)
    }

    /*
     功能：向 DdzMatchActor 投递取消斗地主匹配的请求。
     */
    suspend fun callDdzMatchActorCancelMatch(
        centerCancelDdzMatchAsk: CenterCancelDdzMatchAsk,
    ): CenterCancelDdzMatchAnswer {
        return ddzMatchActorManager.callDdzMatchActorCancelMatch(centerCancelDdzMatchAsk)
    }

    /*
     功能：在 DdzMatchActor 邮箱内统计并返回各斗地主场次当前排队人数。
     */
    fun handleDdzQueueStats(ddzMatchActor: DdzMatchActor): CenterDdzQueueStatsAnswer {
        return ddzMatchActorManager.handleDdzQueueStats(ddzMatchActor)
    }

    /*
     功能：在 DdzMatchActor 邮箱内处理玩家入队并在满 3 人时触发建房。
     */
    suspend fun handleDdzMatchJoinQueue(
        ddzMatchActor: DdzMatchActor,
        centerJoinDdzMatchAsk: CenterJoinDdzMatchAsk,
    ): CenterJoinDdzMatchAnswer {
        return ddzMatchActorManager.handleDdzMatchJoinQueue(ddzMatchActor, centerJoinDdzMatchAsk)
    }

    /*
     功能：在 DdzMatchActor 邮箱内处理玩家移出斗地主匹配队列。
     */
    fun handleDdzMatchCancelQueue(
        ddzMatchActor: DdzMatchActor,
        centerCancelDdzMatchAsk: CenterCancelDdzMatchAsk,
    ): CenterCancelDdzMatchAnswer {
        return ddzMatchActorManager.handleDdzMatchCancelQueue(ddzMatchActor, centerCancelDdzMatchAsk)
    }
}
