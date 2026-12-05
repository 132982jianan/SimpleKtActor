package game.room.rpc

import game.common.service.IService
import game.common.service.SingletonFactory
import game.room.modules.ddz.DdzRoomService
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
import game.rpc.proto.DdzRoomRpcServiceGrpcKt
import game.rpc.proto.DdzRoomTrusteeAnswer
import game.rpc.proto.DdzRoomTrusteeAsk

/*
 功能：Room 节点斗地主玩法独立 gRPC 服务端实现，经 SingletonFactory 零 Bean 转换直接透传 Protobuf 至 DdzRoomService。
 */
class DdzRoomRpcImpl : DdzRoomRpcServiceGrpcKt.DdzRoomRpcServiceCoroutineImplBase(), IService {
    private val ddzRoomService: DdzRoomService
        get() = SingletonFactory.getInst(DdzRoomService::class.java)

    /*
     功能：受理 Center 建房请求，创建纯内存三人斗地主房间 Actor。
     */
    override suspend fun createDdzRoom(request: DdzRoomCreateAsk): DdzRoomCreateAnswer {
        return ddzRoomService.callDdzRoomActorCreate(request)
    }

    /*
     功能：受理玩家断线重连请求，更新最新 Game 节点并推送防透视快照。
     */
    override suspend fun playerReconnect(request: DdzRoomPlayerReconnectAsk): DdzRoomPlayerReconnectAnswer {
        return ddzRoomService.callDdzRoomActorPlayerReconnect(request)
    }

    /*
     功能：受理玩家离线通知，标记离线并立即切入规则托管代打。
     */
    override suspend fun playerOffline(request: DdzRoomPlayerOfflineAsk): DdzRoomPlayerOfflineAnswer {
        return ddzRoomService.callDdzRoomActorPlayerOffline(request)
    }

    /*
     功能：受理斗地主叫分请求（0=不叫 / 1 / 2 / 3）。
     */
    override suspend fun ddzBid(request: DdzRoomBidAsk): DdzRoomBidAnswer {
        return ddzRoomService.callDdzRoomActorBid(request)
    }

    /*
     功能：受理斗地主出牌请求。
     */
    override suspend fun ddzPlay(request: DdzRoomPlayAsk): DdzRoomPlayAnswer {
        return ddzRoomService.callDdzRoomActorPlay(request)
    }

    /*
     功能：受理斗地主不出/过牌请求。
     */
    override suspend fun ddzPass(request: DdzRoomPassAsk): DdzRoomPassAnswer {
        return ddzRoomService.callDdzRoomActorPass(request)
    }

    /*
     功能：受理斗地主手动开启或取消托管请求。
     */
    override suspend fun ddzTrustee(request: DdzRoomTrusteeAsk): DdzRoomTrusteeAnswer {
        return ddzRoomService.callDdzRoomActorTrustee(request)
    }

    /*
     功能：受理读取斗地主房间近期聊天历史请求。
     */
    override suspend fun ddzRoomChatHistory(request: DdzRoomChatHistoryAsk): DdzRoomChatHistoryAnswer {
        return ddzRoomService.callDdzRoomActorChatHistory(request)
    }

    /*
     功能：受理发送斗地主房间聊天消息请求。
     */
    override suspend fun ddzRoomChatSend(request: DdzRoomChatSendAsk): DdzRoomChatSendAnswer {
        return ddzRoomService.callDdzRoomActorChatSend(request)
    }
}
