package game.center.modules.actorHandler

import game.center.modules.fishroommgr.FishRoomRouteService
import game.center.modules.fishroommgr.actor.FishRoomMgrActorId
import game.center.modules.fishroommgr.actor.FishRoomMgrActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterEnterFishRoomAnswer
import game.rpc.proto.CenterEnterFishRoomAsk
import game.rpc.proto.CenterFishRoomClosedAnswer
import game.rpc.proto.CenterFishRoomClosedAsk
import game.rpc.proto.CenterFishRoomListAnswer
import game.rpc.proto.CenterFishRoomListAsk
import game.rpc.proto.CenterFishTierStatsAnswer
import game.rpc.proto.CenterFishTierStatsAsk
import game.rpc.proto.CenterSyncFishRoomStatsAnswer
import game.rpc.proto.CenterSyncFishRoomStatsAsk
import game.rpc.proto.FishRoomMgrQueryPlayerAnswer
import game.rpc.proto.FishRoomMgrQueryPlayerAsk

/*
 功能：FishRoomMgrActor 的消息注册入口。
 */
class FishRoomMgrActorHandler : IActorHandler {
    private val fishRoomRouteService: FishRoomRouteService
        get() = SingletonFactory.getInst(FishRoomRouteService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<FishRoomMgrActorId, FishRoomMgrActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.FishRoomMgrActor）查询各捕鱼场次当前活跃房间数与总人数。
            protoRequestSpawn<CenterFishTierStatsAsk, CenterFishTierStatsAnswer> { actor ->
                fishRoomRouteService.handleFishRoomTierStats(actor)
            }

            //功能：（Game.PlayerActor -> Center.FishRoomMgrActor）查询指定场次的活跃捕鱼房间列表。
            protoRequestSpawn<CenterFishRoomListAsk, CenterFishRoomListAnswer> { actor ->
                fishRoomRouteService.handleFishRoomList(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.FishRoomMgrActor）快速分配或校验指定捕鱼房间并登记玩家路由。
            protoRequestSpawn<CenterEnterFishRoomAsk, CenterEnterFishRoomAnswer> { actor ->
                fishRoomRouteService.handleFishRoomEnter(actor, this)
            }

            /*******************非玩家请求*******************/

            //功能：（Room.FishSceneActor -> Center.FishRoomMgrActor）同步房间人数变动并清理已离房玩家路由。
            protoRequestSpawn<CenterSyncFishRoomStatsAsk, CenterSyncFishRoomStatsAnswer> { actor ->
                fishRoomRouteService.handleFishRoomSyncStats(actor, this)
            }

            //功能：（Room.FishSceneActor -> Center.FishRoomMgrActor）空房回收或停服时注销捕鱼房间与关联路由。
            protoRequestSpawn<CenterFishRoomClosedAsk, CenterFishRoomClosedAnswer> { actor ->
                fishRoomRouteService.handleFishRoomClosed(actor, this)
            }

            //功能：（Center.CenterRpcImpl、Center.MatchActor、Center.DdzMatchActor 或 Center.MjMatchActor -> Center.FishRoomMgrActor）单向只读查询玩家当前捕鱼房间路由。
            protoRequestSpawn<FishRoomMgrQueryPlayerAsk, FishRoomMgrQueryPlayerAnswer> { actor ->
                fishRoomRouteService.handleFishRoomQueryPlayer(actor, this)
            }
        }
    }
}
