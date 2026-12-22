package game.center.modules.mjmatch

import game.center.modules.mjmatch.actor.MjMatchActor
import game.center.modules.mjmatch.manager.MjMatchActorManager
import game.center.modules.mjmatch.actor.MjMatchActorId
import game.center.modules.mjmatch.actor.MjMatchActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterCancelMjMatchAnswer
import game.rpc.proto.CenterCancelMjMatchAsk
import game.rpc.proto.CenterJoinMjMatchAnswer
import game.rpc.proto.CenterJoinMjMatchAsk
import game.rpc.proto.CenterMjQueueStatsAnswer
import game.rpc.proto.CenterMjQueueStatsAsk

/*
 功能：Center 经典麻将多场次匹配领域的唯一对外服务入口。
 */
object MjMatchService : IService {
    private val mjMatchActorManager: MjMatchActorManager
        get() = SingletonFactory.getInst(MjMatchActorManager::class.java)

    /*
     功能：向 MjMatchActor 投递查询各麻将场次排队人数的请求。
     */
    suspend fun callMjMatchActorQueueStats(centerMjQueueStatsAsk: CenterMjQueueStatsAsk): CenterMjQueueStatsAnswer {
        return mjMatchActorManager.callMjMatchActorQueueStats(centerMjQueueStatsAsk)
    }

    /*
     功能：向 MjMatchActor 投递加入指定麻将场次 4 人队列的请求。
     */
    suspend fun callMjMatchActorJoinMatch(centerJoinMjMatchAsk: CenterJoinMjMatchAsk): CenterJoinMjMatchAnswer {
        return mjMatchActorManager.callMjMatchActorJoinMatch(centerJoinMjMatchAsk)
    }

    /*
     功能：向 MjMatchActor 投递取消麻将匹配的请求。
     */
    suspend fun callMjMatchActorCancelMatch(centerCancelMjMatchAsk: CenterCancelMjMatchAsk): CenterCancelMjMatchAnswer {
        return mjMatchActorManager.callMjMatchActorCancelMatch(centerCancelMjMatchAsk)
    }

    /*
     功能：在 MjMatchActor 邮箱内统计并返回各麻将场次当前排队人数。
     */
    fun handleMjQueueStats(mjMatchActor: MjMatchActor): CenterMjQueueStatsAnswer {
        return mjMatchActorManager.handleMjQueueStats(mjMatchActor)
    }

    /*
     功能：在 MjMatchActor 邮箱内处理玩家入队并在满 4 人时触发建房。
     */
    suspend fun handleMjMatchJoinQueue(
        mjMatchActor: MjMatchActor,
        centerJoinMjMatchAsk: CenterJoinMjMatchAsk,
    ): CenterJoinMjMatchAnswer {
        return mjMatchActorManager.handleMjMatchJoinQueue(mjMatchActor, centerJoinMjMatchAsk)
    }

    /*
     功能：在 MjMatchActor 邮箱内处理玩家移出麻将匹配队列。
     */
    fun handleMjMatchCancelQueue(
        mjMatchActor: MjMatchActor,
        centerCancelMjMatchAsk: CenterCancelMjMatchAsk,
    ): CenterCancelMjMatchAnswer {
        return mjMatchActorManager.handleMjMatchCancelQueue(mjMatchActor, centerCancelMjMatchAsk)
    }
}
