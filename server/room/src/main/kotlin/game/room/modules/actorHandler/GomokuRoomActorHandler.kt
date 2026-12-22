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
            protoRequest<GomokuRoomChatHistoryAsk, GomokuRoomChatHistoryAnswer> { gomokuRoomActor ->
                val response = gomokuRoomService.handleGomokuRoomChatHistory(gomokuRoomActor.state)
                GomokuRoomChatHistoryAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）发送五子棋房间聊天消息。
            protoRequest<GomokuRoomChatSendAsk, GomokuRoomChatSendAnswer> { gomokuRoomActor ->
                val response = gomokuRoomService.handleGomokuRoomChatSend(gomokuRoomActor.state, playerId, request)
                GomokuRoomChatSendAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）发起求和。
            protoRequest<GomokuRoomDrawOfferAsk, GomokuRoomDrawOfferAnswer> { gomokuRoomActor ->
                val response = gomokuRoomService.handleGomokuDrawOffer(gomokuRoomActor.state, playerId)
                GomokuRoomDrawOfferAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）回应求和。
            protoRequest<GomokuRoomDrawRespondAsk, GomokuRoomDrawRespondAnswer> { gomokuRoomActor ->
                val response = gomokuRoomService.handleGomokuDrawRespond(gomokuRoomActor, playerId, request)
                GomokuRoomDrawRespondAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）落子。
            protoRequest<GomokuRoomMoveAsk, GomokuRoomMoveAnswer> { gomokuRoomActor ->
                val response = gomokuRoomService.handleGomokuMove(gomokuRoomActor, playerId, request)
                GomokuRoomMoveAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）认输。
            protoRequest<GomokuRoomResignAsk, GomokuRoomResignAnswer> { gomokuRoomActor ->
                val response = gomokuRoomService.handleGomokuResign(gomokuRoomActor, playerId)
                GomokuRoomResignAnswer.newBuilder().setResponse(response).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Center.GomokuMatchActor -> Room.GomokuRoomActor）创建五子棋对局 Actor，初始化棋盘、双方玩家和执棋顺序。
            protoSpawn<GomokuRoomCreateAsk, GomokuRoomCreateAnswer> { gomokuRoomActor ->
                gomokuRoomService.handleGomokuRoomCreate(gomokuRoomActor, this)
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）恢复玩家在房间的在线状态和 Game 路由，向重连客户端发送对局快照。
            protoRequest<GomokuRoomPlayerReconnectAsk, GomokuRoomPlayerReconnectAnswer> { gomokuRoomActor ->
                gomokuRoomService.handleGomokuRoomPlayerReconnect(gomokuRoomActor, this)
            }

            //功能：（Game.PlayerActor -> Room.GomokuRoomActor）标记玩家离线并通知对手，保留对局供重连。
            protoRequest<GomokuRoomPlayerOfflineAsk, GomokuRoomPlayerOfflineAnswer> { gomokuRoomActor ->
                gomokuRoomService.handleGomokuRoomPlayerOffline(gomokuRoomActor, this)
            }

            //功能：（Room.RoomStart.stop -> Room.GomokuRoomActor）关闭本五子棋房间 Actor，结束其邮箱处理。
            protoRequest<GomokuRoomShutdownAsk, GomokuRoomShutdownAnswer> { gomokuRoomActor ->
                gomokuRoomService.handleGomokuRoomShutdown(gomokuRoomActor)
                GomokuRoomShutdownAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
