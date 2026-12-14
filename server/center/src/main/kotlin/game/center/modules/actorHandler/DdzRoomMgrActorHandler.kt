package game.center.modules.actorHandler

import game.center.modules.ddzmatch.actor.DdzMatchActor
import game.center.modules.ddzroommgr.actor.DdzRoomMgrActor
import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.ddzroommgr.actor.DdzRoomMgrActorId
import game.center.modules.ddzroommgr.actor.DdzRoomMgrActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterDdzRoomFinishedAnswer
import game.rpc.proto.CenterDdzRoomFinishedAsk
import game.rpc.proto.DdzRoomMgrQueryPlayerAnswer
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.DdzRoomMgrRegisterAnswer
import game.rpc.proto.DdzRoomMgrRegisterAsk

/*
 功能：DdzRoomMgrActor 的消息注册入口。
 */
class DdzRoomMgrActorHandler : IActorHandler {
    private val ddzRoomRouteService: DdzRoomRouteService
        get() = SingletonFactory.getInst(DdzRoomRouteService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<DdzRoomMgrActorId, DdzRoomMgrActorState> {

            /*******************非玩家请求*******************/

            //功能：（Center.DdzMatchActor -> Center.DdzRoomMgrActor）登记新建斗地主房间路由与三方玩家索引。
            protoRequestSpawn<DdzRoomMgrRegisterAsk, DdzRoomMgrRegisterAnswer> { actor, spawning ->
                ddzRoomRouteService.handleDdzRoomRouteRegister(actor, this, spawning)
            }

            //功能：（Room.DdzRoomActor -> Center.DdzRoomMgrActor）终局时清理斗地主房间路由索引。
            protoRequestSpawn<CenterDdzRoomFinishedAsk, CenterDdzRoomFinishedAnswer> { actor, spawning ->
                ddzRoomRouteService.handleDdzRoomRouteRemove(actor, this, spawning)
            }

            //功能：（Center.CenterRpcImpl、Center.MatchActor 或 Center.DdzMatchActor -> Center.DdzRoomMgrActor）查询玩家当前所在斗地主房间路由。
            protoRequestSpawn<DdzRoomMgrQueryPlayerAsk, DdzRoomMgrQueryPlayerAnswer> { actor, spawning ->
                ddzRoomRouteService.handleDdzRoomRouteQueryPlayer(actor, this, spawning)
            }
        }
    }
}
