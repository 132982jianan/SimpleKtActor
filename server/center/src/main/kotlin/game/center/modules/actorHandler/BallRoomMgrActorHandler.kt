package game.center.modules.actorHandler

import game.center.modules.ballroommgr.BallRoomRouteService
import game.center.modules.ballroommgr.actor.BallRoomMgrActorId
import game.center.modules.ballroommgr.actor.BallRoomMgrActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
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
 功能：BallRoomMgrActor 的消息注册入口。
 */
class BallRoomMgrActorHandler : IActorHandler {
    private val ballRoomRouteService: BallRoomRouteService
        get() = SingletonFactory.getInst(BallRoomRouteService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<BallRoomMgrActorId, BallRoomMgrActorState> {

            /*******************非玩家请求*******************/

            //功能：（Center.BallMatchActor -> Center.BallRoomMgrActor）登记新建球球房间及参战真人路由。
            protoRequestSpawn<BallRoomMgrRegisterAsk, BallRoomMgrRegisterAnswer> { actor, spawning ->
                ballRoomRouteService.ensureBallRoomMgrState(actor, spawning)
                ballRoomRouteService.handleBallRoomMgrRegister(actor, this)
            }

            //功能：（CenterRpcImpl / 各玩法匹配 Actor -> Center.BallRoomMgrActor）查询玩家当前是否处于活跃球球房间中。
            protoRequestSpawn<BallRoomMgrQueryPlayerAsk, BallRoomMgrQueryPlayerAnswer> { actor, spawning ->
                ballRoomRouteService.ensureBallRoomMgrState(actor, spawning)
                ballRoomRouteService.handleBallRoomMgrQueryPlayer(actor, this)
            }

            //功能：（Center.BallMatchActor -> Center.BallRoomMgrActor）查询各球球场次当前在玩真人总人数。
            protoRequestSpawn<BallRoomMgrTierPlayingStatsAsk, BallRoomMgrTierPlayingStatsAnswer> { actor, spawning ->
                ballRoomRouteService.ensureBallRoomMgrState(actor, spawning)
                ballRoomRouteService.handleBallRoomMgrTierPlayingStats(actor)
            }

            //功能：（Room.BallRoomActor -> Center.BallRoomMgrActor）玩家主动离房时注销个人球球路由。
            protoRequestSpawn<CenterBallPlayerLeftRoomAsk, CenterBallPlayerLeftRoomAnswer> { actor, spawning ->
                ballRoomRouteService.ensureBallRoomMgrState(actor, spawning)
                ballRoomRouteService.handleBallRoomMgrPlayerLeft(actor, this)
            }

            //功能：（Room.BallRoomActor -> Center.BallRoomMgrActor）球球房间终局或停服时注销全房路由。
            protoRequestSpawn<CenterBallRoomFinishedAsk, CenterBallRoomFinishedAnswer> { actor, spawning ->
                ballRoomRouteService.ensureBallRoomMgrState(actor, spawning)
                ballRoomRouteService.handleBallRoomMgrRoomFinished(actor, this)
            }
        }
    }
}
