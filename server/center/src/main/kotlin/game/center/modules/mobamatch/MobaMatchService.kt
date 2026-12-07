package game.center.modules.mobamatch

import game.center.modules.mobamatch.manager.MobaMatchActorManager
import game.center.modules.mobamatch.model.MobaMatchActorId
import game.center.modules.mobamatch.model.MobaMatchActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterMobaMatchCancelAnswer
import game.rpc.proto.CenterMobaMatchCancelAsk
import game.rpc.proto.CenterMobaMatchStartAnswer
import game.rpc.proto.CenterMobaMatchStartAsk
import game.rpc.proto.CenterMobaModeStatsAnswer

/*
 功能：Center 5v5 英雄峡谷真人公共匹配领域的唯一对外服务入口。
 */
object MobaMatchService : IService {
    private val mobaMatchActorManager: MobaMatchActorManager
        get() = SingletonFactory.getInst(MobaMatchActorManager::class.java)

    /*
     功能：查询 5v5 真人公共匹配当前排队人数。
     */
    suspend fun callMobaMatchActorModeStats(): CenterMobaModeStatsAnswer {
        return mobaMatchActorManager.callModeStats()
    }

    /*
     功能：加入 5v5 真人公共匹配队列。
     */
    suspend fun callMobaMatchActorJoinMatch(request: CenterMobaMatchStartAsk): CenterMobaMatchStartAnswer {
        return mobaMatchActorManager.callMatchStart(request)
    }

    /*
     功能：取消 5v5 真人公共匹配。
     */
    suspend fun callMobaMatchActorCancelMatch(request: CenterMobaMatchCancelAsk): CenterMobaMatchCancelAnswer {
        return mobaMatchActorManager.callMatchCancel(request)
    }

    // ==================== Actor 邮箱内部委托 ====================

    /*
     功能：在 MobaMatchActor 邮箱内查询当前排队人数。
     */
    fun handleMobaMatchModeStats(
        actor: Actor<MobaMatchActorId, MobaMatchActorState>,
        spawning: Boolean,
    ): CenterMobaModeStatsAnswer {
        return mobaMatchActorManager.handleModeStats(actor, spawning)
    }

    /*
     功能：在 MobaMatchActor 邮箱内执行入队与成局分房。
     */
    suspend fun handleMobaMatchStart(
        actor: Actor<MobaMatchActorId, MobaMatchActorState>,
        request: CenterMobaMatchStartAsk,
        spawning: Boolean,
    ): CenterMobaMatchStartAnswer {
        return mobaMatchActorManager.handleMatchStart(actor, request, spawning)
    }

    /*
     功能：在 MobaMatchActor 邮箱内执行退队取消匹配。
     */
    fun handleMobaMatchCancel(
        actor: Actor<MobaMatchActorId, MobaMatchActorState>,
        request: CenterMobaMatchCancelAsk,
        spawning: Boolean,
    ): CenterMobaMatchCancelAnswer {
        return mobaMatchActorManager.handleMatchCancel(actor, request, spawning)
    }

    /*
     功能：在 MobaMatchActor 邮箱内执行配置化超时补 AI 检测。
     */
    suspend fun handleMobaMatchFillCheck(
        actor: Actor<MobaMatchActorId, MobaMatchActorState>,
        checkSeq: Long,
        spawning: Boolean,
    ) {
        mobaMatchActorManager.handleFillCheckTimeout(actor, checkSeq, spawning)
    }
}
