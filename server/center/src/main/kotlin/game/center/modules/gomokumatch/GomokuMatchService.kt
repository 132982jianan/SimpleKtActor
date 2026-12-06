package game.center.modules.gomokumatch

import game.center.modules.gomokumatch.manager.GomokuMatchActorManager
import game.center.modules.gomokumatch.model.GomokuMatchActorId
import game.center.modules.gomokumatch.model.GomokuMatchActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterCancelGomokuMatchAnswer
import game.rpc.proto.CenterCancelGomokuMatchAsk
import game.rpc.proto.CenterJoinGomokuMatchAnswer
import game.rpc.proto.CenterJoinGomokuMatchAsk

/*
 功能：Center 五子棋匹配领域的唯一对外服务入口（全 Protobuf 通信）。
 */
object GomokuMatchService : IService {
    private val gomokuMatchActorManager: GomokuMatchActorManager
        get() = SingletonFactory.getInst(GomokuMatchActorManager::class.java)

    /*
     功能：受理玩家加入五子棋匹配队列。
     */
    suspend fun callGomokuMatchActorJoinMatch(request: CenterJoinGomokuMatchAsk): CenterJoinGomokuMatchAnswer {
        return gomokuMatchActorManager.callGomokuMatchActorJoinMatch(request)
    }

    /*
     功能：受理玩家取消五子棋匹配或离线自动移出队列。
     */
    suspend fun callGomokuMatchActorCancelMatch(request: CenterCancelGomokuMatchAsk): CenterCancelGomokuMatchAnswer {
        return gomokuMatchActorManager.callGomokuMatchActorCancelMatch(request)
    }

    /*
     功能：将玩家移出五子棋匹配队列，返回实际移除结果供 Game 判定退款。
     */
    fun handleGomokuMatchCancelQueue(
        actor: Actor<GomokuMatchActorId, GomokuMatchActorState>,
        request: CenterCancelGomokuMatchAsk,
        spawning: Boolean,
    ): CenterCancelGomokuMatchAnswer {
        return gomokuMatchActorManager.handleGomokuMatchCancelQueue(actor, request, spawning)
    }

    /*
     功能：将玩家加入五子棋全局匹配队列并尝试配对。
     */
    suspend fun handleGomokuMatchJoinQueue(
        actor: Actor<GomokuMatchActorId, GomokuMatchActorState>,
        request: CenterJoinGomokuMatchAsk,
        spawning: Boolean,
    ): CenterJoinGomokuMatchAnswer {
        return gomokuMatchActorManager.handleGomokuMatchJoinQueue(actor, request, spawning)
    }
}
