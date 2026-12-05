package game.room.modules.actorHandler

import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.room.modules.room.RoomService
import game.room.modules.room.model.RoomActorId
import game.room.modules.room.model.RoomActorState
import game.rpc.proto.ActorAnswer
import game.rpc.proto.RoomChatHistoryAnswer
import game.rpc.proto.RoomChatHistoryAsk
import game.rpc.proto.RoomChatSendAnswer
import game.rpc.proto.RoomChatSendAsk
import game.rpc.proto.RoomCreateAnswer
import game.rpc.proto.RoomCreateAsk
import game.rpc.proto.RoomDrawOfferAnswer
import game.rpc.proto.RoomDrawOfferAsk
import game.rpc.proto.RoomDrawRespondAnswer
import game.rpc.proto.RoomDrawRespondAsk
import game.rpc.proto.RoomMoveAnswer
import game.rpc.proto.RoomMoveAsk
import game.rpc.proto.RoomPlayerOfflineAnswer
import game.rpc.proto.RoomPlayerOfflineAsk
import game.rpc.proto.RoomPlayerReconnectAnswer
import game.rpc.proto.RoomPlayerReconnectAsk
import game.rpc.proto.RoomResignAnswer
import game.rpc.proto.RoomResignAsk
import game.rpc.proto.RoomShutdownAsk

/*
 功能：RoomActor 的消息注册入口。
 */
class RoomActorHandler : IActorHandler {
    private val roomService: RoomService
        get() = SingletonFactory.getInst(RoomService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<RoomActorId, RoomActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Room.RoomActor）读取房间聊天历史。
            protoRequest<RoomChatHistoryAsk, RoomChatHistoryAnswer> { actor ->
                val response = roomService.handleRoomChatHistory(actor.state)
                RoomChatHistoryAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.RoomActor）发送房间聊天消息。
            protoRequest<RoomChatSendAsk, RoomChatSendAnswer> { actor ->
                val response = roomService.handleRoomChatSend(actor.state, playerId, request)
                RoomChatSendAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.RoomActor）发起求和。
            protoRequest<RoomDrawOfferAsk, RoomDrawOfferAnswer> { actor ->
                val response = roomService.handleRoomDrawOffer(actor.state, playerId)
                RoomDrawOfferAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.RoomActor）回应求和。
            protoRequest<RoomDrawRespondAsk, RoomDrawRespondAnswer> { actor ->
                val response = roomService.handleRoomDrawRespond(actor, playerId, request)
                RoomDrawRespondAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.RoomActor）落子。
            protoRequest<RoomMoveAsk, RoomMoveAnswer> { actor ->
                val response = roomService.handleRoomMove(actor, playerId, request)
                RoomMoveAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.RoomActor）认输。
            protoRequest<RoomResignAsk, RoomResignAnswer> { actor ->
                val response = roomService.handleRoomResign(actor, playerId)
                RoomResignAnswer.newBuilder().setResponse(response).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Center.MatchActor -> Room.RoomActor）创建对局 Actor，初始化棋盘、双方玩家和执棋顺序。
            protoSpawn<RoomCreateAsk, RoomCreateAnswer> { actor ->
                roomService.handleRoomCreate(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.RoomActor）恢复玩家在房间的在线状态和 Game 路由，向重连客户端发送对局快照。
            protoRequest<RoomPlayerReconnectAsk, RoomPlayerReconnectAnswer> { actor ->
                roomService.handleRoomPlayerReconnect(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.RoomActor）标记玩家离线并通知对手，保留对局供重连。
            protoRequest<RoomPlayerOfflineAsk, RoomPlayerOfflineAnswer> { actor ->
                roomService.handleRoomPlayerOffline(actor, this)
            }

            //功能：（Room.RoomStart.stop -> Room.RoomActor）关闭本房间 Actor，结束其邮箱处理。
            protoRequest<RoomShutdownAsk, ActorAnswer> { actor ->
                roomService.handleRoomShutdown(actor)
                ActorAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
