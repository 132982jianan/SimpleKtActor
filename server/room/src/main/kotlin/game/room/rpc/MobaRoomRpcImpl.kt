package game.room.rpc

import game.common.service.IService
import game.common.service.SingletonFactory
import game.room.modules.moba.MobaRoomService
import game.rpc.proto.MobaRoomChatHistoryAnswer
import game.rpc.proto.MobaRoomChatHistoryAsk
import game.rpc.proto.MobaRoomChatSendAnswer
import game.rpc.proto.MobaRoomChatSendAsk
import game.rpc.proto.MobaRoomCreateAnswer
import game.rpc.proto.MobaRoomCreateAsk
import game.rpc.proto.MobaRoomFrameInputAnswer
import game.rpc.proto.MobaRoomFrameInputAsk
import game.rpc.proto.MobaRoomLoadProgressAnswer
import game.rpc.proto.MobaRoomLoadProgressAsk
import game.rpc.proto.MobaRoomPickHeroAnswer
import game.rpc.proto.MobaRoomPickHeroAsk
import game.rpc.proto.MobaRoomPlayerOfflineAnswer
import game.rpc.proto.MobaRoomPlayerOfflineAsk
import game.rpc.proto.MobaRoomPlayerReconnectAnswer
import game.rpc.proto.MobaRoomPlayerReconnectAsk
import game.rpc.proto.MobaRoomReportResultAnswer
import game.rpc.proto.MobaRoomReportResultAsk
import game.rpc.proto.MobaRoomRpcServiceGrpcKt
import game.rpc.proto.MobaRoomStateHashAnswer
import game.rpc.proto.MobaRoomStateHashAsk
import game.rpc.proto.MobaRoomSurrenderAnswer
import game.rpc.proto.MobaRoomSurrenderAsk
import game.rpc.proto.MobaRoomSyncFramesAnswer
import game.rpc.proto.MobaRoomSyncFramesAsk

/*
 功能：Room 节点 5v5 英雄峡谷（MOBA）gRPC 服务端实现，零 Bean 转换直接透传 Protobuf 至 MobaRoomService。
 */
class MobaRoomRpcImpl : MobaRoomRpcServiceGrpcKt.MobaRoomRpcServiceCoroutineImplBase(), IService {
    private val mobaRoomService: MobaRoomService
        get() = SingletonFactory.getInst(MobaRoomService::class.java)

    /*
     功能：受理 Center 创建英雄峡谷对局房间请求。
     */
    override suspend fun createMobaRoom(request: MobaRoomCreateAsk): MobaRoomCreateAnswer {
        return mobaRoomService.callMobaRoomCreate(request)
    }

    /*
     功能：受理玩家断线重连恢复英雄峡谷房间请求。
     */
    override suspend fun playerReconnect(request: MobaRoomPlayerReconnectAsk): MobaRoomPlayerReconnectAnswer {
        return mobaRoomService.callMobaRoomPlayerReconnect(request)
    }

    /*
     功能：受理玩家断线离线通知请求。
     */
    override suspend fun playerOffline(request: MobaRoomPlayerOfflineAsk): MobaRoomPlayerOfflineAnswer {
        return mobaRoomService.callMobaRoomPlayerOffline(request)
    }

    /*
     功能：受理盲选阶段选英雄与锁定请求。
     */
    override suspend fun pickHero(request: MobaRoomPickHeroAsk): MobaRoomPickHeroAnswer {
        return mobaRoomService.callMobaRoomPickHero(request)
    }

    /*
     功能：受理 3D 场景加载进度上报请求。
     */
    override suspend fun reportLoadProgress(request: MobaRoomLoadProgressAsk): MobaRoomLoadProgressAnswer {
        return mobaRoomService.callMobaRoomLoadProgress(request)
    }

    /*
     功能：受理局内确定性帧同步操作指令提交请求。
     */
    override suspend fun submitFrameInput(request: MobaRoomFrameInputAsk): MobaRoomFrameInputAnswer {
        return mobaRoomService.callMobaRoomFrameInput(request)
    }

    /*
     功能：受理逻辑核状态哈希抽检上报请求。
     */
    override suspend fun reportStateHash(request: MobaRoomStateHashAsk): MobaRoomStateHashAnswer {
        return mobaRoomService.callMobaRoomStateHash(request)
    }

    /*
     功能：受理重连或补帧分页拉取稀疏历史帧流请求。
     */
    override suspend fun syncFrames(request: MobaRoomSyncFramesAsk): MobaRoomSyncFramesAnswer {
        return mobaRoomService.callMobaRoomSyncFrames(request)
    }

    /*
     功能：受理发起投降、投降表决或人机主动认输请求。
     */
    override suspend fun surrender(request: MobaRoomSurrenderAsk): MobaRoomSurrenderAnswer {
        return mobaRoomService.callMobaRoomSurrender(request)
    }

    /*
     功能：受理客户端终局结果与战绩上报请求。
     */
    override suspend fun reportResult(request: MobaRoomReportResultAsk): MobaRoomReportResultAnswer {
        return mobaRoomService.callMobaRoomReportResult(request)
    }

    /*
     功能：受理读取英雄峡谷房间全员或队内聊天历史请求。
     */
    override suspend fun mobaRoomChatHistory(request: MobaRoomChatHistoryAsk): MobaRoomChatHistoryAnswer {
        return mobaRoomService.callMobaRoomChatHistory(request)
    }

    /*
     功能：受理发送英雄峡谷房间全员或队内聊天消息请求。
     */
    override suspend fun mobaRoomChatSend(request: MobaRoomChatSendAsk): MobaRoomChatSendAnswer {
        return mobaRoomService.callMobaRoomChatSend(request)
    }
}
