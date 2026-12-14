package game.center.modules.actorHandler

import game.center.modules.gomokumatch.actor.GomokuMatchActor
import game.center.modules.gomokuroommgr.actor.GomokuRoomMgrActor
import game.center.modules.gomokuroommgr.GomokuRoomRouteService
import game.center.modules.gomokuroommgr.actor.GomokuRoomMgrActorId
import game.center.modules.gomokuroommgr.actor.GomokuRoomMgrActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterGomokuRoomFinishedAnswer
import game.rpc.proto.CenterGomokuRoomFinishedAsk
import game.rpc.proto.GomokuRoomMgrQueryPlayerAnswer
import game.rpc.proto.GomokuRoomMgrQueryPlayerAsk
import game.rpc.proto.GomokuRoomMgrRegisterAnswer
import game.rpc.proto.GomokuRoomMgrRegisterAsk

/*
 功能：GomokuRoomMgrActor 的消息注册入口。
 */
class GomokuRoomMgrActorHandler : IActorHandler {
    private val gomokuRoomRouteService: GomokuRoomRouteService
        get() = SingletonFactory.getInst(GomokuRoomRouteService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<GomokuRoomMgrActorId, GomokuRoomMgrActorState> {

            /*******************非玩家请求*******************/

            //功能：（Center.GomokuMatchActor -> Center.GomokuRoomMgrActor）记录五子棋房间所在节点及两名玩家的房间归属。
            protoRequestSpawn<GomokuRoomMgrRegisterAsk, GomokuRoomMgrRegisterAnswer> { actor, spawning ->
                gomokuRoomRouteService.handleGomokuRoomRouteRegister(actor, this, spawning)
            }

            //功能：（Room.GomokuRoomActor -> Center.GomokuRoomMgrActor）删除已结束五子棋房间的路由，并清理仍指向该房间的玩家索引。
            protoRequestSpawn<CenterGomokuRoomFinishedAsk, CenterGomokuRoomFinishedAnswer> { actor, spawning ->
                gomokuRoomRouteService.handleGomokuRoomRouteRemove(actor, this, spawning)
            }

            //功能：（Game.PlayerActor -> Center.CenterRpcImpl.playerOnline -> Center.GomokuRoomMgrActor，或跨玩法匹配/进房互斥查询）查询玩家是否有未结束的五子棋对局，返回房间 ID 和 Room 节点供重连或互斥检查。
            protoRequestSpawn<GomokuRoomMgrQueryPlayerAsk, GomokuRoomMgrQueryPlayerAnswer> { actor, spawning ->
                gomokuRoomRouteService.handleGomokuRoomRouteQueryPlayer(actor, this, spawning)
            }
        }
    }
}
