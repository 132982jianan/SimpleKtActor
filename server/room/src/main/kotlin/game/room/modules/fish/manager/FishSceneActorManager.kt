package game.room.modules.fish.manager

import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.FishFireResp
import game.proto.FishSitDownResp
import game.proto.FishSwitchCannonResp
import game.room.modules.fish.model.FishSceneActorId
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
import game.rpc.proto.FishSceneShutdownAsk

/*
 功能：FishSceneActor 邮箱投递与生命周期总控管理器。
 */
object FishSceneActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    /*
     功能：向 FishSceneActor 投递建房请求。
     */
    suspend fun callFishSceneActorCreate(request: FishRoomCreateAsk): FishRoomCreateAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomCreateAnswer.newBuilder().setOk(false).setMessage("捕鱼场景 Actor 创建失败").build()
    }

    /*
     功能：向 FishSceneActor 投递玩家加入观战请求。
     */
    suspend fun callFishSceneActorJoin(request: FishRoomJoinAsk): FishRoomJoinAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomJoinAnswer.newBuilder().setCode(ErrorCode.FishRoomNotFound).build()
    }

    /*
     功能：向 FishSceneActor 投递玩家离房请求。
     */
    suspend fun callFishSceneActorLeave(request: FishRoomLeaveAsk): FishRoomLeaveAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomLeaveAnswer.newBuilder().setCode(ErrorCode.FishRoomNotFound).build()
    }

    /*
     功能：向 FishSceneActor 投递玩家断线重连请求。
     */
    suspend fun callFishSceneActorReconnect(request: FishRoomPlayerReconnectAsk): FishRoomPlayerReconnectAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomPlayerReconnectAnswer.newBuilder()
                .setOk(false)
                .setCode(ErrorCode.FishRoomNotFound)
                .build()
    }

    /*
     功能：向 FishSceneActor 投递玩家断线事件。
     */
    suspend fun callFishSceneActorOffline(request: FishRoomPlayerOfflineAsk): FishRoomPlayerOfflineAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomPlayerOfflineAnswer.newBuilder().setOk(false).setRemoved(true).build()
    }

    /*
     功能：向 FishSceneActor 投递玩家入座或换座请求。
     */
    suspend fun callFishSceneActorSitDown(request: FishRoomSitDownAsk): FishRoomSitDownAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomSitDownAnswer.newBuilder()
                .setResponse(FishSitDownResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build())
                .setAcceptedBringIn(false)
                .build()
    }

    /*
     功能：向 FishSceneActor 投递玩家主动离座转为观战请求。
     */
    suspend fun callFishSceneActorStandUp(request: FishRoomStandUpAsk): FishRoomStandUpAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomStandUpAnswer.newBuilder().setCode(ErrorCode.FishRoomNotFound).build()
    }

    /*
     功能：向 FishSceneActor 投递切换炮台倍率请求。
     */
    suspend fun callFishSceneActorSwitchCannon(request: FishRoomSwitchCannonAsk): FishRoomSwitchCannonAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomSwitchCannonAnswer.newBuilder()
                .setResponse(FishSwitchCannonResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build())
                .build()
    }

    /*
     功能：向 FishSceneActor 投递开炮请求。
     */
    suspend fun callFishSceneActorFire(request: FishRoomFireAsk): FishRoomFireAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomFireAnswer.newBuilder()
                .setResponse(FishFireResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build())
                .build()
    }

    /*
     功能：向 FishSceneActor 投递在座玩家直充子弹请求。
     */
    suspend fun callFishSceneActorAddSeatBullets(request: FishRoomAddSeatBulletsAsk): FishRoomAddSeatBulletsAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomAddSeatBulletsAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 FishSceneActor 投递读取房间聊天历史请求。
     */
    suspend fun callFishSceneActorChatHistory(request: FishRoomChatHistoryAsk): FishRoomChatHistoryAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomChatHistoryAnswer.newBuilder()
                .setResponse(
                    ChatHistoryResp.newBuilder()
                        .setCode(ErrorCode.FishRoomNotFound)
                        .setChannel(ChatChannel.ChatRoom)
                        .build(),
                )
                .build()
    }

    /*
     功能：向 FishSceneActor 投递发送房间聊天消息请求。
     */
    suspend fun callFishSceneActorChatSend(request: FishRoomChatSendAsk): FishRoomChatSendAnswer {
        return actorManagerService.callProto(FishSceneActorId(request.roomId), request)
            ?: FishRoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build())
                .build()
    }

    /*
     功能：优雅停服时向本节点全部 FishSceneActor 同步发送结清关闭通知并等待结清完成。
     */
    suspend fun callAllFishSceneActorShutdown() {
        actorManagerService.finalizeProto(
            FishSceneActorId::class,
            FishSceneShutdownAsk.newBuilder().setReason("Room 节点优雅停服").build(),
        )
    }
}
