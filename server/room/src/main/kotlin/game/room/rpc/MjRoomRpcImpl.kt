package game.room.rpc

import game.common.service.IService
import game.common.service.SingletonFactory
import game.room.modules.mj.MjRoomService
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
import game.rpc.proto.MjRoomRpcServiceGrpcKt
import game.rpc.proto.MjRoomTrusteeAnswer
import game.rpc.proto.MjRoomTrusteeAsk

/*
 功能：Room 节点经典大众麻将玩法独立 gRPC 服务端实现，经 SingletonFactory 零 Bean 转换直接透传 Protobuf 至 MjRoomService。
 */
class MjRoomRpcImpl : MjRoomRpcServiceGrpcKt.MjRoomRpcServiceCoroutineImplBase(), IService {
    private val mjRoomService: MjRoomService
        get() = SingletonFactory.getInst(MjRoomService::class.java)

    /*
     功能：受理 Center 建房请求，创建纯内存四人麻将房间 Actor。
     */
    override suspend fun createMjRoom(mjRoomCreateAsk: MjRoomCreateAsk): MjRoomCreateAnswer {
        return mjRoomService.callMjRoomActorCreate(mjRoomCreateAsk)
    }

    /*
     功能：受理玩家断线重连请求，更新最新 Game 节点并推送防透视快照。
     */
    override suspend fun playerReconnect(mjRoomPlayerReconnectAsk: MjRoomPlayerReconnectAsk): MjRoomPlayerReconnectAnswer {
        return mjRoomService.callMjRoomActorPlayerReconnect(mjRoomPlayerReconnectAsk)
    }

    /*
     功能：受理玩家离线通知，标记离线并切入托管代打。
     */
    override suspend fun playerOffline(mjRoomPlayerOfflineAsk: MjRoomPlayerOfflineAsk): MjRoomPlayerOfflineAnswer {
        return mjRoomService.callMjRoomActorPlayerOffline(mjRoomPlayerOfflineAsk)
    }

    /*
     功能：受理麻将出牌请求。
     */
    override suspend fun mjDiscard(mjRoomDiscardAsk: MjRoomDiscardAsk): MjRoomDiscardAnswer {
        return mjRoomService.callMjRoomActorDiscard(mjRoomDiscardAsk)
    }

    /*
     功能：受理麻将吃牌请求。
     */
    override suspend fun mjChi(mjRoomChiAsk: MjRoomChiAsk): MjRoomChiAnswer {
        return mjRoomService.callMjRoomActorChi(mjRoomChiAsk)
    }

    /*
     功能：受理麻将碰牌请求。
     */
    override suspend fun mjPeng(mjRoomPengAsk: MjRoomPengAsk): MjRoomPengAnswer {
        return mjRoomService.callMjRoomActorPeng(mjRoomPengAsk)
    }

    /*
     功能：受理麻将杠牌请求（直杠/补杠/暗杠）。
     */
    override suspend fun mjGang(mjRoomGangAsk: MjRoomGangAsk): MjRoomGangAnswer {
        return mjRoomService.callMjRoomActorGang(mjRoomGangAsk)
    }

    /*
     功能：受理麻将胡牌请求（自摸/点炮/抢杠胡）。
     */
    override suspend fun mjHu(mjRoomHuAsk: MjRoomHuAsk): MjRoomHuAnswer {
        return mjRoomService.callMjRoomActorHu(mjRoomHuAsk)
    }

    /*
     功能：受理麻将过牌请求。
     */
    override suspend fun mjPass(mjRoomPassAsk: MjRoomPassAsk): MjRoomPassAnswer {
        return mjRoomService.callMjRoomActorPass(mjRoomPassAsk)
    }

    /*
     功能：受理麻将手动开启或取消托管请求。
     */
    override suspend fun mjTrustee(mjRoomTrusteeAsk: MjRoomTrusteeAsk): MjRoomTrusteeAnswer {
        return mjRoomService.callMjRoomActorTrustee(mjRoomTrusteeAsk)
    }

    /*
     功能：受理读取麻将房间近期聊天历史请求。
     */
    override suspend fun mjRoomChatHistory(mjRoomChatHistoryAsk: MjRoomChatHistoryAsk): MjRoomChatHistoryAnswer {
        return mjRoomService.callMjRoomActorChatHistory(mjRoomChatHistoryAsk)
    }

    /*
     功能：受理发送麻将房间聊天消息请求。
     */
    override suspend fun mjRoomChatSend(mjRoomChatSendAsk: MjRoomChatSendAsk): MjRoomChatSendAnswer {
        return mjRoomService.callMjRoomActorChatSend(mjRoomChatSendAsk)
    }
}
