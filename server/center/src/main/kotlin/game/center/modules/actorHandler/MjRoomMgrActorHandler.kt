package game.center.modules.actorHandler

import game.center.modules.ddzmatch.actor.DdzMatchActor
import game.center.modules.mjmatch.actor.MjMatchActor
import game.center.modules.mjroommgr.actor.MjRoomMgrActor
import game.center.modules.mjroommgr.MjRoomRouteService
import game.center.modules.mjroommgr.actor.MjRoomMgrActorId
import game.center.modules.mjroommgr.actor.MjRoomMgrActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterMjRoomFinishedAnswer
import game.rpc.proto.CenterMjRoomFinishedAsk
import game.rpc.proto.MjRoomMgrQueryPlayerAnswer
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import game.rpc.proto.MjRoomMgrRegisterAnswer
import game.rpc.proto.MjRoomMgrRegisterAsk

/*
 功能：MjRoomMgrActor 的消息注册入口。
 */
class MjRoomMgrActorHandler : IActorHandler {
    private val mjRoomRouteService: MjRoomRouteService
        get() = SingletonFactory.getInst(MjRoomRouteService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<MjRoomMgrActorId, MjRoomMgrActorState> {

            /*******************非玩家请求*******************/

            //功能：（Center.MjMatchActor -> Center.MjRoomMgrActor）登记新建麻将房间路由与四方玩家索引。
            protoRequestSpawn<MjRoomMgrRegisterAsk, MjRoomMgrRegisterAnswer> { actor, spawning ->
                mjRoomRouteService.handleMjRoomRouteRegister(actor, this, spawning)
            }

            //功能：（Room.MjRoomActor -> Center.MjRoomMgrActor）终局时清理麻将房间路由索引。
            protoRequestSpawn<CenterMjRoomFinishedAsk, CenterMjRoomFinishedAnswer> { actor, spawning ->
                mjRoomRouteService.handleMjRoomRouteRemove(actor, this, spawning)
            }

            //功能：（Center.CenterRpcImpl、Center.MatchActor、Center.DdzMatchActor 或 Center.MjMatchActor -> Center.MjRoomMgrActor）查询玩家当前所在麻将房间路由。
            protoRequestSpawn<MjRoomMgrQueryPlayerAsk, MjRoomMgrQueryPlayerAnswer> { actor, spawning ->
                mjRoomRouteService.handleMjRoomRouteQueryPlayer(actor, this, spawning)
            }
        }
    }
}
