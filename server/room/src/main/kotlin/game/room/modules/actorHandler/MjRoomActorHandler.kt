package game.room.modules.actorHandler

import game.common.actor.Actor
import game.room.modules.mj.actor.MjRoomActor
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.room.modules.mj.MjRoomService
import game.room.modules.mj.actor.MjRoomActorId
import game.room.modules.mj.actor.MjRoomActorState
import game.rpc.proto.MjRoomChatHistoryAnswer
import game.rpc.proto.MjRoomChatHistoryAsk
import game.rpc.proto.MjRoomChatSendAnswer
import game.rpc.proto.MjRoomChatSendAsk
import game.rpc.proto.MjRoomChiAnswer
import game.rpc.proto.MjRoomChiAsk
import game.rpc.proto.MjRoomCreateAnswer
import game.rpc.proto.MjRoomCreateAsk
import game.rpc.proto.MjRoomDiscardAnswer
import game.rpc.proto.MjRoomDiscardAsk
import game.rpc.proto.MjRoomGangAnswer
import game.rpc.proto.MjRoomGangAsk
import game.rpc.proto.MjRoomHuAnswer
import game.rpc.proto.MjRoomHuAsk
import game.rpc.proto.MjRoomPassAnswer
import game.rpc.proto.MjRoomPassAsk
import game.rpc.proto.MjRoomPengAnswer
import game.rpc.proto.MjRoomPengAsk
import game.rpc.proto.MjRoomPlayerOfflineAnswer
import game.rpc.proto.MjRoomPlayerOfflineAsk
import game.rpc.proto.MjRoomPlayerReconnectAnswer
import game.rpc.proto.MjRoomPlayerReconnectAsk
import game.rpc.proto.MjRoomShutdownAnswer
import game.rpc.proto.MjRoomShutdownAsk
import game.rpc.proto.MjRoomTrusteeAnswer
import game.rpc.proto.MjRoomTrusteeAsk
import game.rpc.proto.MjRoomTurnTimeoutAnswer
import game.rpc.proto.MjRoomTurnTimeoutAsk

/*
 功能：MjRoomActor 的消息注册入口。
 */
class MjRoomActorHandler : IActorHandler {
    private val mjRoomService: MjRoomService
        get() = SingletonFactory.getInst(MjRoomService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<MjRoomActorId, MjRoomActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Room.MjRoomActor）执行麻将出牌。
            protoRequest<MjRoomDiscardAsk, MjRoomDiscardAnswer> { actor ->
                val response = mjRoomService.handleMjRoomDiscard(actor, playerId, request)
                MjRoomDiscardAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.MjRoomActor）执行麻将吃牌。
            protoRequest<MjRoomChiAsk, MjRoomChiAnswer> { actor ->
                val response = mjRoomService.handleMjRoomChi(actor, playerId, request)
                MjRoomChiAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.MjRoomActor）执行麻将碰牌。
            protoRequest<MjRoomPengAsk, MjRoomPengAnswer> { actor ->
                val response = mjRoomService.handleMjRoomPeng(actor, playerId)
                MjRoomPengAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.MjRoomActor）执行麻将杠牌（直杠/补杠/暗杠）。
            protoRequest<MjRoomGangAsk, MjRoomGangAnswer> { actor ->
                val response = mjRoomService.handleMjRoomGang(actor, playerId, request)
                MjRoomGangAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.MjRoomActor）执行麻将胡牌（自摸/点炮/抢杠胡）。
            protoRequest<MjRoomHuAsk, MjRoomHuAnswer> { actor ->
                val response = mjRoomService.handleMjRoomHu(actor, playerId)
                MjRoomHuAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.MjRoomActor）执行麻将过牌。
            protoRequest<MjRoomPassAsk, MjRoomPassAnswer> { actor ->
                val response = mjRoomService.handleMjRoomPass(actor, playerId)
                MjRoomPassAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.MjRoomActor）切换麻将玩家托管状态。
            protoRequest<MjRoomTrusteeAsk, MjRoomTrusteeAnswer> { actor ->
                val response = mjRoomService.handleMjRoomTrustee(actor.state, playerId, request)
                MjRoomTrusteeAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.MjRoomActor）读取麻将房间聊天历史。
            protoRequest<MjRoomChatHistoryAsk, MjRoomChatHistoryAnswer> { actor ->
                val response = mjRoomService.handleMjRoomChatHistory(actor.state)
                MjRoomChatHistoryAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.MjRoomActor）发送麻将房间聊天消息。
            protoRequest<MjRoomChatSendAsk, MjRoomChatSendAnswer> { actor ->
                val response = mjRoomService.handleMjRoomChatSend(actor.state, playerId, request)
                MjRoomChatSendAnswer.newBuilder().setResponse(response).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Center.MjMatchActor -> Room.MjRoomActor）创建麻将房间，初始化四家座位、洗牌发牌并开启首轮出牌倒计时。
            protoSpawn<MjRoomCreateAsk, MjRoomCreateAnswer> { actor ->
                mjRoomService.handleMjRoomCreate(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MjRoomActor）恢复重连玩家的 Game 路由、取消托管并私发防透视快照。
            protoRequest<MjRoomPlayerReconnectAsk, MjRoomPlayerReconnectAnswer> { actor ->
                mjRoomService.handleMjRoomPlayerReconnect(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MjRoomActor）标记玩家离线并切入托管代打。
            protoRequest<MjRoomPlayerOfflineAsk, MjRoomPlayerOfflineAnswer> { actor ->
                mjRoomService.handleMjRoomPlayerOffline(actor, this)
            }

            //功能：（Room.MjRoomTimerManager -> Room.MjRoomActor）处理出牌或响应窗口倒计时超时与托管自动代打。
            protoRequest<MjRoomTurnTimeoutAsk, MjRoomTurnTimeoutAnswer> { actor ->
                mjRoomService.handleMjRoomTurnTimeout(actor, turnSeq)
                MjRoomTurnTimeoutAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Room.RoomStart.stop -> Room.MjRoomActor）取消倒计时并关闭本麻将房间 Actor。
            protoRequest<MjRoomShutdownAsk, MjRoomShutdownAnswer> { actor ->
                mjRoomService.handleMjRoomShutdown(actor)
                MjRoomShutdownAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
