package game.center.modules.mobamatch

import game.center.modules.mobamatch.actor.MobaMatchActor
import game.center.modules.mobamatch.manager.MobaMatchActorManager
import game.center.modules.mobamatch.actor.MobaMatchActorId
import game.center.modules.mobamatch.actor.MobaMatchActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterMobaMatchCancelAnswer
import game.rpc.proto.CenterMobaMatchCancelAsk
import game.rpc.proto.CenterMobaMatchStartAnswer
import game.rpc.proto.CenterMobaMatchStartAsk
import game.rpc.proto.CenterMobaModeStatsAnswer
import game.rpc.proto.MobaMatchFillCheckAnswer
import game.rpc.proto.MobaMatchFillCheckAsk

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
    suspend fun callMobaMatchActorJoinMatch(
        centerMobaMatchStartAsk: CenterMobaMatchStartAsk,
    ): CenterMobaMatchStartAnswer {
        return mobaMatchActorManager.callMatchStart(centerMobaMatchStartAsk)
    }

    /*
     功能：取消 5v5 真人公共匹配。
     */
    suspend fun callMobaMatchActorCancelMatch(
        centerMobaMatchCancelAsk: CenterMobaMatchCancelAsk,
    ): CenterMobaMatchCancelAnswer {
        return mobaMatchActorManager.callMatchCancel(centerMobaMatchCancelAsk)
    }

    // ==================== Actor 邮箱内部委托 ====================

    /*
     功能：在 MobaMatchActor 邮箱内查询当前排队人数。
     */
    fun handleMobaMatchModeStats(mobaMatchActor: MobaMatchActor): CenterMobaModeStatsAnswer {
        return mobaMatchActorManager.handleModeStats(mobaMatchActor)
    }

    /*
     功能：在 MobaMatchActor 邮箱内执行入队与成局分房。
     */
    suspend fun handleMobaMatchStart(
        mobaMatchActor: MobaMatchActor,
        centerMobaMatchStartAsk: CenterMobaMatchStartAsk,
    ): CenterMobaMatchStartAnswer {
        return mobaMatchActorManager.handleMatchStart(mobaMatchActor, centerMobaMatchStartAsk)
    }

    /*
     功能：在 MobaMatchActor 邮箱内执行退队取消匹配。
     */
    fun handleMobaMatchCancel(
        mobaMatchActor: MobaMatchActor,
        centerMobaMatchCancelAsk: CenterMobaMatchCancelAsk,
    ): CenterMobaMatchCancelAnswer {
        return mobaMatchActorManager.handleMatchCancel(mobaMatchActor, centerMobaMatchCancelAsk)
    }

    /*
     功能：在 MobaMatchActor 邮箱内执行配置化超时补 AI 检测。
     */
    suspend fun handleMobaMatchFillCheck(
        mobaMatchActor: MobaMatchActor,
        mobaMatchFillCheckAsk: MobaMatchFillCheckAsk,
    ): MobaMatchFillCheckAnswer {
        mobaMatchActorManager.handleFillCheckTimeout(mobaMatchActor, mobaMatchFillCheckAsk.checkSeq)
        return MobaMatchFillCheckAnswer.newBuilder().setOk(true).build()
    }
}
