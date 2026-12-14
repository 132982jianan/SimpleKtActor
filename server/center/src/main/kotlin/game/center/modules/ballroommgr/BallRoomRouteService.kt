package game.center.modules.ballroommgr

import game.center.modules.ballroommgr.actor.BallRoomMgrActor
import game.center.modules.ballroommgr.actor.BallRoomMgrActorId
import game.center.modules.ballroommgr.manager.BallRoomMgrActorManager
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.BallRoomMgrQueryPlayerAnswer
import game.rpc.proto.BallRoomMgrQueryPlayerAsk
import game.rpc.proto.BallRoomMgrRegisterAnswer
import game.rpc.proto.BallRoomMgrRegisterAsk
import game.rpc.proto.BallRoomMgrTierPlayingStatsAnswer
import game.rpc.proto.BallRoomMgrTierPlayingStatsAsk
import game.rpc.proto.CenterBallPlayerLeftRoomAnswer
import game.rpc.proto.CenterBallPlayerLeftRoomAsk
import game.rpc.proto.CenterBallRoomFinishedAnswer
import game.rpc.proto.CenterBallRoomFinishedAsk

/*
 功能：球球大作战房间路由领域唯一对外入口。
 */
object BallRoomRouteService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val manager: BallRoomMgrActorManager
        get() = SingletonFactory.getInst(BallRoomMgrActorManager::class.java)

    /*
     功能：向 BallRoomMgrActor 登记新建球球房间路由。
     */
    suspend fun callBallRoomMgrActorRegisterRoom(ask: BallRoomMgrRegisterAsk): BallRoomMgrRegisterAnswer {
        return actorManagerService.callProto(BallRoomMgrActorId, ask)
            ?: BallRoomMgrRegisterAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 BallRoomMgrActor 查询指定玩家是否处于活跃球球房间中。
     */
    suspend fun callBallRoomMgrActorQueryPlayerRoom(ask: BallRoomMgrQueryPlayerAsk): BallRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(BallRoomMgrActorId, ask)
            ?: BallRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }

    /*
     功能：查询各球球场次当前在玩真人总人数。
     */
    suspend fun callBallRoomMgrActorTierPlayingStats(): BallRoomMgrTierPlayingStatsAnswer {
        return actorManagerService.callProto(BallRoomMgrActorId, BallRoomMgrTierPlayingStatsAsk.getDefaultInstance())
            ?: BallRoomMgrTierPlayingStatsAnswer.getDefaultInstance()
    }

    /*
     功能：玩家主动退房时从球球路由表注销该玩家。
     */
    suspend fun callBallRoomMgrActorPlayerLeftRoom(ask: CenterBallPlayerLeftRoomAsk): CenterBallPlayerLeftRoomAnswer {
        return actorManagerService.callProto(BallRoomMgrActorId, ask)
            ?: CenterBallPlayerLeftRoomAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：球球房间结束时注销房间与玩家路由。
     */
    suspend fun callBallRoomMgrActorRoomFinished(ask: CenterBallRoomFinishedAsk): CenterBallRoomFinishedAnswer {
        return actorManagerService.callProto(BallRoomMgrActorId, ask)
            ?: CenterBallRoomFinishedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：在 BallRoomMgrActor 邮箱内确保状态已初始化。
     */
    fun ensureBallRoomMgrState(actor: BallRoomMgrActor, spawning: Boolean) {
        manager.ensureState(actor, spawning)
    }

    /*
     功能：在 BallRoomMgrActor 邮箱内登记新建球球房间。
     */
    fun handleBallRoomMgrRegister(actor: BallRoomMgrActor, ask: BallRoomMgrRegisterAsk): BallRoomMgrRegisterAnswer {
        return manager.handleRegisterRoom(actor, ask)
    }

    /*
     功能：在 BallRoomMgrActor 邮箱内查询玩家所在球球房间。
     */
    fun handleBallRoomMgrQueryPlayer(actor: BallRoomMgrActor, ask: BallRoomMgrQueryPlayerAsk): BallRoomMgrQueryPlayerAnswer {
        return manager.handleQueryPlayer(actor, ask)
    }

    /*
     功能：在 BallRoomMgrActor 邮箱内注销主动离房玩家路由。
     */
    fun handleBallRoomMgrPlayerLeft(actor: BallRoomMgrActor, ask: CenterBallPlayerLeftRoomAsk): CenterBallPlayerLeftRoomAnswer {
        return manager.handlePlayerLeftRoom(actor, ask)
    }

    /*
     功能：在 BallRoomMgrActor 邮箱内注销终局球球房间路由。
     */
    fun handleBallRoomMgrRoomFinished(actor: BallRoomMgrActor, ask: CenterBallRoomFinishedAsk): CenterBallRoomFinishedAnswer {
        return manager.handleRoomFinished(actor, ask)
    }

    /*
     功能：在 BallRoomMgrActor 邮箱内汇总各场次在玩真人人数。
     */
    fun handleBallRoomMgrTierPlayingStats(actor: BallRoomMgrActor): BallRoomMgrTierPlayingStatsAnswer {
        return manager.handleTierPlayingStats(actor)
    }
}
