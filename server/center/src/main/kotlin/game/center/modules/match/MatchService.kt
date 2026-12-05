package game.center.modules.match

import game.center.modules.match.manager.MatchActorManager
import game.center.modules.match.model.MatchActorId
import game.center.modules.match.model.MatchActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterCancelMatchAnswer
import game.rpc.proto.CenterCancelMatchAsk
import game.rpc.proto.CenterJoinMatchAnswer
import game.rpc.proto.CenterJoinMatchAsk

/*
 功能：Center 全局匹配领域的唯一对外服务入口（全 Protobuf 通信）。
 */
object MatchService : IService {
    // 全局 FIFO 匹配 Actor 管理器
    private val matchActorManager: MatchActorManager
        get() = SingletonFactory.getInst(MatchActorManager::class.java)

    /*
     功能：受理玩家加入匹配队列。
     */
    suspend fun callMatchActorJoinMatch(request: CenterJoinMatchAsk): CenterJoinMatchAnswer {
        return matchActorManager.callMatchActorJoinMatch(request)
    }

    /*
     功能：受理玩家取消匹配或离线自动移出队列。
     */
    suspend fun callMatchActorCancelMatch(request: CenterCancelMatchAsk): CenterCancelMatchAnswer {
        return matchActorManager.callMatchActorCancelMatch(request)
    }

    /*
     功能：将玩家移出匹配队列，返回实际移除结果供 Game 判定退款。
     */
    fun handleMatchCancelQueue(
        actor: Actor<MatchActorId, MatchActorState>,
        request: CenterCancelMatchAsk,
        spawning: Boolean,
    ): CenterCancelMatchAnswer {
        return matchActorManager.handleMatchCancelQueue(actor, request, spawning)
    }

    /*
     功能：将玩家加入全局匹配队列并尝试配对。
     */
    suspend fun handleMatchJoinQueue(
        actor: Actor<MatchActorId, MatchActorState>,
        request: CenterJoinMatchAsk,
        spawning: Boolean,
    ): CenterJoinMatchAnswer {
        return matchActorManager.handleMatchJoinQueue(actor, request, spawning)
    }
}
