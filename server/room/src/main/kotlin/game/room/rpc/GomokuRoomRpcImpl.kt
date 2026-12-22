package game.room.rpc

import game.common.service.IService
import game.common.service.SingletonFactory
import game.room.modules.gomoku.GomokuRoomService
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
import game.rpc.proto.GomokuRoomRpcServiceGrpcKt

/*
 功能：Room 节点五子棋玩法 gRPC 服务端实现，经 SingletonFactory 零 Bean 转换直接透传 Protobuf 至 GomokuRoomService。
 */
class GomokuRoomRpcImpl : GomokuRoomRpcServiceGrpcKt.GomokuRoomRpcServiceCoroutineImplBase(), IService {
    private val gomokuRoomService: GomokuRoomService
        get() = SingletonFactory.getInst(GomokuRoomService::class.java)

    /*
     功能：受理 Center 建房请求，创建纯内存双人五子棋房间 Actor。
     */
    override suspend fun createGomokuRoom(gomokuRoomCreateAsk: GomokuRoomCreateAsk): GomokuRoomCreateAnswer {
        return gomokuRoomService.callGomokuRoomActorCreate(gomokuRoomCreateAsk)
    }

    /*
     功能：受理五子棋玩家断线重连请求，更新最新 Game 节点并下发全量房间快照。
     */
    override suspend fun playerReconnect(gomokuRoomPlayerReconnectAsk: GomokuRoomPlayerReconnectAsk): GomokuRoomPlayerReconnectAnswer {
        return gomokuRoomService.callGomokuRoomActorPlayerReconnect(gomokuRoomPlayerReconnectAsk)
    }

    /*
     功能：受理五子棋玩家断线通知，标记离线并通知对手在线状态变更。
     */
    override suspend fun playerOffline(gomokuRoomPlayerOfflineAsk: GomokuRoomPlayerOfflineAsk): GomokuRoomPlayerOfflineAnswer {
        return gomokuRoomService.callGomokuRoomActorPlayerOffline(gomokuRoomPlayerOfflineAsk)
    }

    /*
     功能：受理读取五子棋房间近期聊天历史请求。
     */
    override suspend fun gomokuRoomChatHistory(gomokuRoomChatHistoryAsk: GomokuRoomChatHistoryAsk): GomokuRoomChatHistoryAnswer {
        return gomokuRoomService.callGomokuRoomActorChatHistory(gomokuRoomChatHistoryAsk)
    }

    /*
     功能：受理发送五子棋房间聊天消息请求并广播双方。
     */
    override suspend fun gomokuRoomChatSend(gomokuRoomChatSendAsk: GomokuRoomChatSendAsk): GomokuRoomChatSendAnswer {
        return gomokuRoomService.callGomokuRoomActorChatSend(gomokuRoomChatSendAsk)
    }

    /*
     功能：受理五子棋玩家发起求和请求。
     */
    override suspend fun gomokuDrawOffer(gomokuRoomDrawOfferAsk: GomokuRoomDrawOfferAsk): GomokuRoomDrawOfferAnswer {
        return gomokuRoomService.callGomokuRoomActorDrawOffer(gomokuRoomDrawOfferAsk)
    }

    /*
     功能：受理五子棋玩家同意或拒绝求和的回应请求。
     */
    override suspend fun gomokuDrawRespond(gomokuRoomDrawRespondAsk: GomokuRoomDrawRespondAsk): GomokuRoomDrawRespondAnswer {
        return gomokuRoomService.callGomokuRoomActorDrawRespond(gomokuRoomDrawRespondAsk)
    }

    /*
     功能：受理五子棋玩家落子请求并推进棋局胜负判定。
     */
    override suspend fun gomokuMove(gomokuRoomMoveAsk: GomokuRoomMoveAsk): GomokuRoomMoveAnswer {
        return gomokuRoomService.callGomokuRoomActorMove(gomokuRoomMoveAsk)
    }

    /*
     功能：受理五子棋玩家认输请求并触发终局结算。
     */
    override suspend fun gomokuResign(gomokuRoomResignAsk: GomokuRoomResignAsk): GomokuRoomResignAnswer {
        return gomokuRoomService.callGomokuRoomActorResign(gomokuRoomResignAsk)
    }
}
