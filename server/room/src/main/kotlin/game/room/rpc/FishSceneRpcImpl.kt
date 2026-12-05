package game.room.rpc

import game.common.service.IService
import game.common.service.SingletonFactory
import game.room.modules.fish.FishSceneService
import game.rpc.proto.FishRoomAddSeatBulletsAnswer
import game.rpc.proto.FishRoomAddSeatBulletsAsk
import game.rpc.proto.FishRoomChatHistoryAnswer
import game.rpc.proto.FishRoomChatHistoryAsk
import game.rpc.proto.FishRoomChatSendAnswer
import game.rpc.proto.FishRoomChatSendAsk
import game.rpc.proto.FishRoomCreateAnswer
import game.rpc.proto.FishRoomCreateAsk
import game.rpc.proto.FishRoomFireAnswer
import game.rpc.proto.FishRoomFireAsk
import game.rpc.proto.FishRoomJoinAnswer
import game.rpc.proto.FishRoomJoinAsk
import game.rpc.proto.FishRoomLeaveAnswer
import game.rpc.proto.FishRoomLeaveAsk
import game.rpc.proto.FishRoomPlayerOfflineAnswer
import game.rpc.proto.FishRoomPlayerOfflineAsk
import game.rpc.proto.FishRoomPlayerReconnectAnswer
import game.rpc.proto.FishRoomPlayerReconnectAsk
import game.rpc.proto.FishRoomSitDownAnswer
import game.rpc.proto.FishRoomSitDownAsk
import game.rpc.proto.FishRoomStandUpAnswer
import game.rpc.proto.FishRoomStandUpAsk
import game.rpc.proto.FishRoomSwitchCannonAnswer
import game.rpc.proto.FishRoomSwitchCannonAsk
import game.rpc.proto.FishSceneRpcServiceGrpcKt

/*
 功能：Room 节点多人在线捕鱼 gRPC 服务端实现，零 Bean 转换直接透传 Protobuf 至 FishSceneService。
 */
class FishSceneRpcImpl : FishSceneRpcServiceGrpcKt.FishSceneRpcServiceCoroutineImplBase(), IService {
    private val fishSceneService: FishSceneService
        get() = SingletonFactory.getInst(FishSceneService::class.java)

    /*
     功能：受理 Center 通知创建纯内存捕鱼场景房间请求。
     */
    override suspend fun createFishRoom(request: FishRoomCreateAsk): FishRoomCreateAnswer {
        return fishSceneService.callFishSceneCreate(request)
    }

    /*
     功能：受理 Game 玩家以观战态加入捕鱼房间请求。
     */
    override suspend fun joinFishRoom(request: FishRoomJoinAsk): FishRoomJoinAnswer {
        return fishSceneService.callFishSceneJoin(request)
    }

    /*
     功能：受理 Game 玩家离开捕鱼房间请求。
     */
    override suspend fun leaveFishRoom(request: FishRoomLeaveAsk): FishRoomLeaveAnswer {
        return fishSceneService.callFishSceneLeave(request)
    }

    /*
     功能：受理 Game 玩家断线重连恢复捕鱼房间请求。
     */
    override suspend fun playerReconnect(request: FishRoomPlayerReconnectAsk): FishRoomPlayerReconnectAnswer {
        return fishSceneService.callFishSceneReconnect(request)
    }

    /*
     功能：受理 Game 玩家断线事件通知。
     */
    override suspend fun playerOffline(request: FishRoomPlayerOfflineAsk): FishRoomPlayerOfflineAnswer {
        return fishSceneService.callFishSceneOffline(request)
    }

    /*
     功能：受理 Game 玩家入座或换座请求。
     */
    override suspend fun sitDown(request: FishRoomSitDownAsk): FishRoomSitDownAnswer {
        return fishSceneService.callFishSceneSitDown(request)
    }

    /*
     功能：受理 Game 在座玩家主动离座转为观战请求。
     */
    override suspend fun standUp(request: FishRoomStandUpAsk): FishRoomStandUpAnswer {
        return fishSceneService.callFishSceneStandUp(request)
    }

    /*
     功能：受理 Game 切换炮台倍率请求。
     */
    override suspend fun switchCannon(request: FishRoomSwitchCannonAsk): FishRoomSwitchCannonAnswer {
        return fishSceneService.callFishSceneSwitchCannon(request)
    }

    /*
     功能：受理 Game 发射炮弹请求。
     */
    override suspend fun fire(request: FishRoomFireAsk): FishRoomFireAnswer {
        return fishSceneService.callFishSceneFire(request)
    }

    /*
     功能：受理 Game 在座玩家房内购弹直充座位弹夹请求。
     */
    override suspend fun addSeatBullets(request: FishRoomAddSeatBulletsAsk): FishRoomAddSeatBulletsAnswer {
        return fishSceneService.callFishSceneAddSeatBullets(request)
    }

    /*
     功能：受理 Game 读取捕鱼房间聊天历史请求。
     */
    override suspend fun fishRoomChatHistory(request: FishRoomChatHistoryAsk): FishRoomChatHistoryAnswer {
        return fishSceneService.callFishSceneChatHistory(request)
    }

    /*
     功能：受理 Game 发送捕鱼房间聊天消息请求。
     */
    override suspend fun fishRoomChatSend(request: FishRoomChatSendAsk): FishRoomChatSendAnswer {
        return fishSceneService.callFishSceneChatSend(request)
    }
}
