package game.room.modules.actorHandler

import game.common.actor.Actor
import game.room.modules.gomoku.actor.GomokuRoomActor
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.room.modules.gomoku.GomokuRoomService
import game.room.modules.gomoku.actor.GomokuRoomActorId
import game.room.modules.gomoku.actor.GomokuRoomActorState
import game.rpc.proto.GomokuRoomChatHistoryAnswer
import game.rpc.proto.GomokuRoomChatHistoryAsk
import game.rpc.proto.GomokuRoomChatSendAnswer
import game.rpc.proto.GomokuRoomChatSendAsk
import game.rpc.proto.GomokuRoomCreateAnswer
import game.rpc.proto.GomokuRoomCreateAsk
import game.rpc.proto.GomokuRoomDrawOfferAnswer
import game.rpc.proto.GomokuRoomDrawOfferAsk
import game.rpc.proto.GomokuRoomDrawRespondAnswer
import game.rpc.proto.GomokuRoomDrawRespondAsk
import game.rpc.proto.GomokuRoomMoveAnswer
import game.rpc.proto.GomokuRoomMoveAsk
import game.rpc.proto.GomokuRoomPlayerOfflineAnswer
import game.rpc.proto.GomokuRoomPlayerOfflineAsk
import game.rpc.proto.GomokuRoomPlayerReconnectAnswer
import game.rpc.proto.GomokuRoomPlayerReconnectAsk
import game.rpc.proto.GomokuRoomResignAnswer
import game.rpc.proto.GomokuRoomResignAsk
import game.rpc.proto.GomokuRoomShutdownAnswer
import game.rpc.proto.GomokuRoomShutdownAsk

/*
 功能：GomokuRoomActor 的消息注册入口。
 */
class GomokuRoomActorHandler : IActorHandler {
    private val gomokuRoomService: GomokuRoomService
        get() = SingletonFactory.getInst(GomokuRoomService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<GomokuRoomActorId, GomokuRoomActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）读取五子棋房间聊天历史。
            protoRequest<GomokuRoomChatHistoryAsk, GomokuRoomChatHistoryAnswer> { actor ->
                val response = gomokuRoomService.handleGomokuRoomChatHistory(actor.state)
                GomokuRoomChatHistoryAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）发送五子棋房间聊天消息。
            protoRequest<GomokuRoomChatSendAsk, GomokuRoomChatSendAnswer> { actor ->
                val response = gomokuRoomService.handleGomokuRoomChatSend(actor.state, playerId, request)
                GomokuRoomChatSendAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）发起求和。
            protoRequest<GomokuRoomDrawOfferAsk, GomokuRoomDrawOfferAnswer> { actor ->
                val response = gomokuRoomService.handleGomokuDrawOffer(actor.state, playerId)
                GomokuRoomDrawOfferAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）回应求和。
            protoRequest<GomokuRoomDrawRespondAsk, GomokuRoomDrawRespondAnswer> { actor ->
                val response = gomokuRoomService.handleGomokuDrawRespond(actor, playerId, request)
                GomokuRoomDrawRespondAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）落子。
            protoRequest<GomokuRoomMoveAsk, GomokuRoomMoveAnswer> { actor ->
                val response = gomokuRoomService.handleGomokuMove(actor, playerId, request)
                GomokuRoomMoveAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）认输。
            protoRequest<GomokuRoomResignAsk, GomokuRoomResignAnswer> { actor ->
                val response = gomokuRoomService.handleGomokuResign(actor, playerId)
                GomokuRoomResignAnswer.newBuilder().setResponse(response).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Center.GomokuMatchActor -> Room.GomokuRoomActor）创建五子棋对局 Actor，初始化棋盘、双方玩家和执棋顺序。
            protoSpawn<GomokuRoomCreateAsk, GomokuRoomCreateAnswer> { actor ->
                gomokuRoomService.handleGomokuRoomCreate(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）恢复玩家在房间的在线状态和 Game 路由，向重连客户端发送对局快照。
            protoRequest<GomokuRoomPlayerReconnectAsk, GomokuRoomPlayerReconnectAnswer> { actor ->
                gomokuRoomService.handleGomokuRoomPlayerReconnect(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）标记玩家离线并通知对手，保留对局供重连。
            protoRequest<GomokuRoomPlayerOfflineAsk, GomokuRoomPlayerOfflineAnswer> { actor ->
                gomokuRoomService.handleGomokuRoomPlayerOffline(actor, this)
            }

            //功能：（Room.RoomStart.stop -> Room.GomokuRoomActor）关闭本五子棋房间 Actor，结束其邮箱处理。
            protoRequest<GomokuRoomShutdownAsk, GomokuRoomShutdownAnswer> { actor ->
                gomokuRoomService.handleGomokuRoomShutdown(actor)
                GomokuRoomShutdownAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
