package game.center.modules.actorHandler

import game.center.modules.roommgr.RoomRouteService
import game.center.modules.roommgr.model.RoomMgrActorId
import game.center.modules.roommgr.model.RoomMgrActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterRoomFinishedAnswer
import game.rpc.proto.CenterRoomFinishedAsk
import game.rpc.proto.RoomMgrQueryPlayerAnswer
import game.rpc.proto.RoomMgrQueryPlayerAsk
import game.rpc.proto.RoomMgrRegisterAnswer
import game.rpc.proto.RoomMgrRegisterAsk

/*
 功能：RoomMgrActor 的消息注册入口。
 */
class RoomMgrActorHandler : IActorHandler {
    private val roomRouteService: RoomRouteService
        get() = SingletonFactory.getInst(RoomRouteService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<RoomMgrActorId, RoomMgrActorState> {

            /*******************非玩家请求*******************/

            //功能：（Center.MatchActor -> Center.RoomMgrActor）记录房间所在节点及两名玩家的房间归属。
            protoRequestSpawn<RoomMgrRegisterAsk, RoomMgrRegisterAnswer> { actor, spawning ->
                roomRouteService.handleRoomRouteRegister(actor, this, spawning)
            }

            //功能：（Room.RoomActor -> Center.RoomMgrActor）删除已结束房间的路由，并清理仍指向该房间的玩家索引。
            protoRequestSpawn<CenterRoomFinishedAsk, CenterRoomFinishedAnswer> { actor, spawning ->
                roomRouteService.handleRoomRouteRemove(actor, this, spawning)
            }

            //功能：（Game.PlayerActor -> Center.CenterRpcImpl.playerOnline -> Center.RoomMgrActor，或 Center.MatchActor -> Center.RoomMgrActor）查询玩家是否有未结束的对局，返回房间 ID 和 Room 节点供重连或匹配检查。
            protoRequestSpawn<RoomMgrQueryPlayerAsk, RoomMgrQueryPlayerAnswer> { actor, spawning ->
                roomRouteService.handleRoomRouteQueryPlayer(actor, this, spawning)
            }
        }
    }
}
