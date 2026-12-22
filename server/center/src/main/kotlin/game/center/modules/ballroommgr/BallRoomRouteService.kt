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
    suspend fun callBallRoomMgrActorRegisterRoom(
        ballRoomMgrRegisterAsk: BallRoomMgrRegisterAsk,
    ): BallRoomMgrRegisterAnswer {
        return actorManagerService.callProto(BallRoomMgrActorId, ballRoomMgrRegisterAsk)
            ?: BallRoomMgrRegisterAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 BallRoomMgrActor 查询指定玩家是否处于活跃球球房间中。
     */
    suspend fun callBallRoomMgrActorQueryPlayerRoom(
        ballRoomMgrQueryPlayerAsk: BallRoomMgrQueryPlayerAsk,
    ): BallRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(BallRoomMgrActorId, ballRoomMgrQueryPlayerAsk)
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
    suspend fun callBallRoomMgrActorPlayerLeftRoom(
        centerBallPlayerLeftRoomAsk: CenterBallPlayerLeftRoomAsk,
    ): CenterBallPlayerLeftRoomAnswer {
        return actorManagerService.callProto(BallRoomMgrActorId, centerBallPlayerLeftRoomAsk)
            ?: CenterBallPlayerLeftRoomAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：球球房间结束时注销房间与玩家路由。
     */
    suspend fun callBallRoomMgrActorRoomFinished(
        centerBallRoomFinishedAsk: CenterBallRoomFinishedAsk,
    ): CenterBallRoomFinishedAnswer {
        return actorManagerService.callProto(BallRoomMgrActorId, centerBallRoomFinishedAsk)
            ?: CenterBallRoomFinishedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：在 BallRoomMgrActor 邮箱内登记新建球球房间。
     */
    fun handleBallRoomMgrRegister(
        ballRoomMgrActor: BallRoomMgrActor,
        ballRoomMgrRegisterAsk: BallRoomMgrRegisterAsk,
    ): BallRoomMgrRegisterAnswer {
        return manager.handleRegisterRoom(ballRoomMgrActor, ballRoomMgrRegisterAsk)
    }

    /*
     功能：在 BallRoomMgrActor 邮箱内查询玩家所在球球房间。
     */
    fun handleBallRoomMgrQueryPlayer(
        ballRoomMgrActor: BallRoomMgrActor,
        ballRoomMgrQueryPlayerAsk: BallRoomMgrQueryPlayerAsk,
    ): BallRoomMgrQueryPlayerAnswer {
        return manager.handleQueryPlayer(ballRoomMgrActor, ballRoomMgrQueryPlayerAsk)
    }

    /*
     功能：在 BallRoomMgrActor 邮箱内注销主动离房玩家路由。
     */
    fun handleBallRoomMgrPlayerLeft(
        ballRoomMgrActor: BallRoomMgrActor,
        centerBallPlayerLeftRoomAsk: CenterBallPlayerLeftRoomAsk,
    ): CenterBallPlayerLeftRoomAnswer {
        return manager.handlePlayerLeftRoom(ballRoomMgrActor, centerBallPlayerLeftRoomAsk)
    }

    /*
     功能：在 BallRoomMgrActor 邮箱内注销终局球球房间路由。
     */
    fun handleBallRoomMgrRoomFinished(
        ballRoomMgrActor: BallRoomMgrActor,
        centerBallRoomFinishedAsk: CenterBallRoomFinishedAsk,
    ): CenterBallRoomFinishedAnswer {
        return manager.handleRoomFinished(ballRoomMgrActor, centerBallRoomFinishedAsk)
    }

    /*
     功能：在 BallRoomMgrActor 邮箱内汇总各场次在玩真人人数。
     */
    fun handleBallRoomMgrTierPlayingStats(ballRoomMgrActor: BallRoomMgrActor): BallRoomMgrTierPlayingStatsAnswer {
        return manager.handleTierPlayingStats(ballRoomMgrActor)
    }
}
