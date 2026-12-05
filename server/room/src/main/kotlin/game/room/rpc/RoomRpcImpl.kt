package game.room.rpc

import game.common.service.IService
import game.common.service.SingletonFactory
import game.room.modules.room.RoomService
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
import game.rpc.proto.RoomRpcServiceGrpcKt

/*
 功能：Room 节点 gRPC 服务端实现，经 SingletonFactory 零 Bean 转换直接透传 Protobuf 至 RoomService。
 */
class RoomRpcImpl : RoomRpcServiceGrpcKt.RoomRpcServiceCoroutineImplBase(), IService {
    private val roomService: RoomService
        get() = SingletonFactory.getInst(RoomService::class.java)

    /*
     功能：受理 Center 建房请求，创建纯内存双人五子棋房间 Actor。
     */
    override suspend fun createRoom(request: RoomCreateAsk): RoomCreateAnswer {
        return roomService.callRoomActorCreate(request)
    }

    /*
     功能：受理五子棋玩家断线重连请求，更新最新 Game 节点并下发全量房间快照。
     */
    override suspend fun playerReconnect(request: RoomPlayerReconnectAsk): RoomPlayerReconnectAnswer {
        return roomService.callRoomActorPlayerReconnect(request)
    }

    /*
     功能：受理五子棋玩家断线通知，标记离线并通知对手在线状态变更。
     */
    override suspend fun playerOffline(request: RoomPlayerOfflineAsk): RoomPlayerOfflineAnswer {
        return roomService.callRoomActorPlayerOffline(request)
    }

    /*
     功能：受理读取五子棋房间近期聊天历史请求。
     */
    override suspend fun roomChatHistory(request: RoomChatHistoryAsk): RoomChatHistoryAnswer {
        return roomService.callRoomActorChatHistory(request)
    }

    /*
     功能：受理发送五子棋房间聊天消息请求并广播双方。
     */
    override suspend fun roomChatSend(request: RoomChatSendAsk): RoomChatSendAnswer {
        return roomService.callRoomActorChatSend(request)
    }

    /*
     功能：受理五子棋玩家发起求和请求。
     */
    override suspend fun roomDrawOffer(request: RoomDrawOfferAsk): RoomDrawOfferAnswer {
        return roomService.callRoomActorDrawOffer(request)
    }

    /*
     功能：受理五子棋玩家同意或拒绝求和的回应请求。
     */
    override suspend fun roomDrawRespond(request: RoomDrawRespondAsk): RoomDrawRespondAnswer {
        return roomService.callRoomActorDrawRespond(request)
    }

    /*
     功能：受理五子棋玩家落子请求并推进棋局胜负判定。
     */
    override suspend fun roomMove(request: RoomMoveAsk): RoomMoveAnswer {
        return roomService.callRoomActorMove(request)
    }

    /*
     功能：受理五子棋玩家认输请求并触发终局结算。
     */
    override suspend fun roomResign(request: RoomResignAsk): RoomResignAnswer {
        return roomService.callRoomActorResign(request)
    }
}
