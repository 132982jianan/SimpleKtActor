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
import game.room.modules.fish.actor.FishSceneActorId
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
    suspend fun callFishSceneActorCreate(fishRoomCreateAsk: FishRoomCreateAsk): FishRoomCreateAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomCreateAsk.roomId), fishRoomCreateAsk)
            ?: FishRoomCreateAnswer.newBuilder().setOk(false).setMessage("捕鱼场景 Actor 创建失败").build()
    }

    /*
     功能：向 FishSceneActor 投递玩家加入观战请求。
     */
    suspend fun callFishSceneActorJoin(fishRoomJoinAsk: FishRoomJoinAsk): FishRoomJoinAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomJoinAsk.roomId), fishRoomJoinAsk)
            ?: FishRoomJoinAnswer.newBuilder().setCode(ErrorCode.FishRoomNotFound).build()
    }

    /*
     功能：向 FishSceneActor 投递玩家离房请求。
     */
    suspend fun callFishSceneActorLeave(fishRoomLeaveAsk: FishRoomLeaveAsk): FishRoomLeaveAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomLeaveAsk.roomId), fishRoomLeaveAsk)
            ?: FishRoomLeaveAnswer.newBuilder().setCode(ErrorCode.FishRoomNotFound).build()
    }

    /*
     功能：向 FishSceneActor 投递玩家断线重连请求。
     */
    suspend fun callFishSceneActorReconnect(fishRoomPlayerReconnectAsk: FishRoomPlayerReconnectAsk): FishRoomPlayerReconnectAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomPlayerReconnectAsk.roomId), fishRoomPlayerReconnectAsk)
            ?: FishRoomPlayerReconnectAnswer.newBuilder()
                .setOk(false)
                .setCode(ErrorCode.FishRoomNotFound)
                .build()
    }

    /*
     功能：向 FishSceneActor 投递玩家断线事件。
     */
    suspend fun callFishSceneActorOffline(fishRoomPlayerOfflineAsk: FishRoomPlayerOfflineAsk): FishRoomPlayerOfflineAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomPlayerOfflineAsk.roomId), fishRoomPlayerOfflineAsk)
            ?: FishRoomPlayerOfflineAnswer.newBuilder().setOk(false).setRemoved(true).build()
    }

    /*
     功能：向 FishSceneActor 投递玩家入座或换座请求。
     */
    suspend fun callFishSceneActorSitDown(fishRoomSitDownAsk: FishRoomSitDownAsk): FishRoomSitDownAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomSitDownAsk.roomId), fishRoomSitDownAsk)
            ?: FishRoomSitDownAnswer.newBuilder()
                .setResponse(FishSitDownResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build())
                .setAcceptedBringIn(false)
                .build()
    }

    /*
     功能：向 FishSceneActor 投递玩家主动离座转为观战请求。
     */
    suspend fun callFishSceneActorStandUp(fishRoomStandUpAsk: FishRoomStandUpAsk): FishRoomStandUpAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomStandUpAsk.roomId), fishRoomStandUpAsk)
            ?: FishRoomStandUpAnswer.newBuilder().setCode(ErrorCode.FishRoomNotFound).build()
    }

    /*
     功能：向 FishSceneActor 投递切换炮台倍率请求。
     */
    suspend fun callFishSceneActorSwitchCannon(fishRoomSwitchCannonAsk: FishRoomSwitchCannonAsk): FishRoomSwitchCannonAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomSwitchCannonAsk.roomId), fishRoomSwitchCannonAsk)
            ?: FishRoomSwitchCannonAnswer.newBuilder()
                .setResponse(FishSwitchCannonResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build())
                .build()
    }

    /*
     功能：向 FishSceneActor 投递开炮请求。
     */
    suspend fun callFishSceneActorFire(fishRoomFireAsk: FishRoomFireAsk): FishRoomFireAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomFireAsk.roomId), fishRoomFireAsk)
            ?: FishRoomFireAnswer.newBuilder()
                .setResponse(FishFireResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build())
                .build()
    }

    /*
     功能：向 FishSceneActor 投递在座玩家直充子弹请求。
     */
    suspend fun callFishSceneActorAddSeatBullets(fishRoomAddSeatBulletsAsk: FishRoomAddSeatBulletsAsk): FishRoomAddSeatBulletsAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomAddSeatBulletsAsk.roomId), fishRoomAddSeatBulletsAsk)
            ?: FishRoomAddSeatBulletsAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 FishSceneActor 投递读取房间聊天历史请求。
     */
    suspend fun callFishSceneActorChatHistory(fishRoomChatHistoryAsk: FishRoomChatHistoryAsk): FishRoomChatHistoryAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomChatHistoryAsk.roomId), fishRoomChatHistoryAsk)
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
    suspend fun callFishSceneActorChatSend(fishRoomChatSendAsk: FishRoomChatSendAsk): FishRoomChatSendAnswer {
        return actorManagerService.callProto(FishSceneActorId(fishRoomChatSendAsk.roomId), fishRoomChatSendAsk)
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
