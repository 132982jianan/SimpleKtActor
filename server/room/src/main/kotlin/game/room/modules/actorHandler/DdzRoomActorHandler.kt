package game.room.modules.actorHandler

import game.common.actor.Actor
import game.room.modules.ddz.actor.DdzRoomActor
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.room.modules.ddz.DdzRoomService
import game.room.modules.ddz.actor.DdzRoomActorId
import game.room.modules.ddz.actor.DdzRoomActorState
import game.rpc.proto.DdzRoomBidAnswer
import game.rpc.proto.DdzRoomBidAsk
import game.rpc.proto.DdzRoomChatHistoryAnswer
import game.rpc.proto.DdzRoomChatHistoryAsk
import game.rpc.proto.DdzRoomChatSendAnswer
import game.rpc.proto.DdzRoomChatSendAsk
import game.rpc.proto.DdzRoomCreateAnswer
import game.rpc.proto.DdzRoomCreateAsk
import game.rpc.proto.DdzRoomPassAnswer
import game.rpc.proto.DdzRoomPassAsk
import game.rpc.proto.DdzRoomPlayAnswer
import game.rpc.proto.DdzRoomPlayAsk
import game.rpc.proto.DdzRoomPlayerOfflineAnswer
import game.rpc.proto.DdzRoomPlayerOfflineAsk
import game.rpc.proto.DdzRoomPlayerReconnectAnswer
import game.rpc.proto.DdzRoomPlayerReconnectAsk
import game.rpc.proto.DdzRoomShutdownAnswer
import game.rpc.proto.DdzRoomShutdownAsk
import game.rpc.proto.DdzRoomTrusteeAnswer
import game.rpc.proto.DdzRoomTrusteeAsk
import game.rpc.proto.DdzRoomTurnTimeoutAnswer
import game.rpc.proto.DdzRoomTurnTimeoutAsk

/*
 功能：DdzRoomActor 的消息注册入口。
 */
class DdzRoomActorHandler : IActorHandler {
    private val ddzRoomService: DdzRoomService
        get() = SingletonFactory.getInst(DdzRoomService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<DdzRoomActorId, DdzRoomActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Room.DdzRoomActor）执行斗地主叫分。
            protoRequest<DdzRoomBidAsk, DdzRoomBidAnswer> { ddzRoomActor ->
                val response = ddzRoomService.handleDdzRoomBid(ddzRoomActor, playerId, request)
                DdzRoomBidAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.DdzRoomActor）执行斗地主出牌。
            protoRequest<DdzRoomPlayAsk, DdzRoomPlayAnswer> { ddzRoomActor ->
                val response = ddzRoomService.handleDdzRoomPlay(ddzRoomActor, playerId, request)
                DdzRoomPlayAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.DdzRoomActor）执行斗地主不出/过牌。
            protoRequest<DdzRoomPassAsk, DdzRoomPassAnswer> { ddzRoomActor ->
                val response = ddzRoomService.handleDdzRoomPass(ddzRoomActor, playerId)
                DdzRoomPassAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.DdzRoomActor）切换玩家托管状态。
            protoRequest<DdzRoomTrusteeAsk, DdzRoomTrusteeAnswer> { ddzRoomActor ->
                val response = ddzRoomService.handleDdzRoomTrustee(ddzRoomActor.state, playerId, request)
                DdzRoomTrusteeAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.DdzRoomActor）读取斗地主房间聊天历史。
            protoRequest<DdzRoomChatHistoryAsk, DdzRoomChatHistoryAnswer> { ddzRoomActor ->
                val response = ddzRoomService.handleDdzRoomChatHistory(ddzRoomActor.state)
                DdzRoomChatHistoryAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.DdzRoomActor）发送斗地主房间聊天消息。
            protoRequest<DdzRoomChatSendAsk, DdzRoomChatSendAnswer> { ddzRoomActor ->
                val response = ddzRoomService.handleDdzRoomChatSend(ddzRoomActor.state, playerId, request)
                DdzRoomChatSendAnswer.newBuilder().setResponse(response).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Center.DdzMatchActor -> Room.DdzRoomActor）创建斗地主房间，初始化三家座位、洗牌发牌并开启叫分倒计时。
            protoSpawn<DdzRoomCreateAsk, DdzRoomCreateAnswer> { ddzRoomActor ->
                ddzRoomService.handleDdzRoomCreate(ddzRoomActor, this)
            }

            //功能：（Game.PlayerActor -> Room.DdzRoomActor）恢复重连玩家的 Game 路由、取消托管并私发防透视快照。
            protoRequest<DdzRoomPlayerReconnectAsk, DdzRoomPlayerReconnectAnswer> { ddzRoomActor ->
                ddzRoomService.handleDdzRoomPlayerReconnect(ddzRoomActor, this)
            }

            //功能：（Game.PlayerActor -> Room.DdzRoomActor）标记玩家离线并立即切入规则托管代打。
            protoRequest<DdzRoomPlayerOfflineAsk, DdzRoomPlayerOfflineAnswer> { ddzRoomActor ->
                ddzRoomService.handleDdzRoomPlayerOffline(ddzRoomActor, this)
            }

            //功能：（Room.DdzRoomTimerManager -> Room.DdzRoomActor）处理轮次倒计时超时或托管自动代打。
            protoRequest<DdzRoomTurnTimeoutAsk, DdzRoomTurnTimeoutAnswer> { ddzRoomActor ->
                ddzRoomService.handleDdzRoomTurnTimeout(ddzRoomActor, turnSeq)
                DdzRoomTurnTimeoutAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Room.RoomStart.stop -> Room.DdzRoomActor）取消倒计时并关闭本斗地主房间 Actor。
            protoRequest<DdzRoomShutdownAsk, DdzRoomShutdownAnswer> { ddzRoomActor ->
                ddzRoomService.handleDdzRoomShutdown(ddzRoomActor)
                DdzRoomShutdownAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
