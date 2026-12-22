package game.room.modules.ddz

import game.room.modules.ddz.actor.DdzRoomActor
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.DdzBidReq
import game.proto.DdzBidResp
import game.proto.DdzPassResp
import game.proto.DdzPlayReq
import game.proto.DdzPlayResp
import game.proto.DdzTrusteeReq
import game.proto.DdzTrusteeResp
import game.proto.ErrorCode
import game.room.modules.ddz.manager.DdzRoomActorManager
import game.room.modules.ddz.manager.DdzRoomLifecycleManager
import game.room.modules.ddz.manager.DdzRoomPlayManager
import game.room.modules.ddz.manager.DdzRoomTimerManager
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
import game.rpc.proto.DdzRoomTrusteeAnswer
import game.rpc.proto.DdzRoomTrusteeAsk

/*
 功能：Room 节点斗地主玩法领域的唯一对外服务入口。
 */
object DdzRoomService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val ddzRoomActorManager: DdzRoomActorManager
        get() = SingletonFactory.getInst(DdzRoomActorManager::class.java)

    private val ddzRoomLifecycleManager: DdzRoomLifecycleManager
        get() = SingletonFactory.getInst(DdzRoomLifecycleManager::class.java)

    private val ddzRoomPlayManager: DdzRoomPlayManager
        get() = SingletonFactory.getInst(DdzRoomPlayManager::class.java)

    private val ddzRoomTimerManager: DdzRoomTimerManager
        get() = SingletonFactory.getInst(DdzRoomTimerManager::class.java)

    // ==================== 外部投递至 DdzRoomActor ====================

    /*
     功能：向 DdzRoomActor 投递建房请求，创建纯内存三人斗地主房间。
     */
    suspend fun callDdzRoomActorCreate(ddzRoomCreateAsk: DdzRoomCreateAsk): DdzRoomCreateAnswer {
        return ddzRoomActorManager.callDdzRoomActorCreate(ddzRoomCreateAsk)
    }

    /*
     功能：向 DdzRoomActor 投递玩家断线重连请求。
     */
    suspend fun callDdzRoomActorPlayerReconnect(ddzRoomPlayerReconnectAsk: DdzRoomPlayerReconnectAsk): DdzRoomPlayerReconnectAnswer {
        return ddzRoomActorManager.callDdzRoomActorPlayerReconnect(ddzRoomPlayerReconnectAsk)
    }

    /*
     功能：向 DdzRoomActor 投递玩家离线通知请求。
     */
    suspend fun callDdzRoomActorPlayerOffline(ddzRoomPlayerOfflineAsk: DdzRoomPlayerOfflineAsk): DdzRoomPlayerOfflineAnswer {
        return ddzRoomActorManager.callDdzRoomActorPlayerOffline(ddzRoomPlayerOfflineAsk)
    }

    /*
     功能：停服时向本节点全部活跃 DdzRoomActor 广播关闭通知。
     */
    suspend fun callAllDdzRoomActorShutdown() {
        ddzRoomActorManager.callAllDdzRoomActorShutdown()
    }

    /*
     功能：将斗地主叫分请求交给对应 DdzRoomActor 串行处理。
     */
    suspend fun callDdzRoomActorBid(ddzRoomBidAsk: DdzRoomBidAsk): DdzRoomBidAnswer {
        return actorManagerService.callProto(DdzRoomActorId(ddzRoomBidAsk.roomId), ddzRoomBidAsk)
            ?: DdzRoomBidAnswer.newBuilder()
                .setResponse(DdzBidResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound))
                .build()
    }

    /*
     功能：将斗地主出牌请求交给对应 DdzRoomActor 串行处理。
     */
    suspend fun callDdzRoomActorPlay(ddzRoomPlayAsk: DdzRoomPlayAsk): DdzRoomPlayAnswer {
        return actorManagerService.callProto(DdzRoomActorId(ddzRoomPlayAsk.roomId), ddzRoomPlayAsk)
            ?: DdzRoomPlayAnswer.newBuilder()
                .setResponse(DdzPlayResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound))
                .build()
    }

    /*
     功能：将斗地主不出/过牌请求交给对应 DdzRoomActor 串行处理。
     */
    suspend fun callDdzRoomActorPass(ddzRoomPassAsk: DdzRoomPassAsk): DdzRoomPassAnswer {
        return actorManagerService.callProto(DdzRoomActorId(ddzRoomPassAsk.roomId), ddzRoomPassAsk)
            ?: DdzRoomPassAnswer.newBuilder()
                .setResponse(DdzPassResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound))
                .build()
    }

    /*
     功能：将托管状态切换请求交给对应 DdzRoomActor 串行处理。
     */
    suspend fun callDdzRoomActorTrustee(ddzRoomTrusteeAsk: DdzRoomTrusteeAsk): DdzRoomTrusteeAnswer {
        return actorManagerService.callProto(DdzRoomActorId(ddzRoomTrusteeAsk.roomId), ddzRoomTrusteeAsk)
            ?: DdzRoomTrusteeAnswer.newBuilder()
                .setResponse(DdzTrusteeResp.newBuilder().setCode(ErrorCode.DdzRoomNotFound))
                .build()
    }

    /*
     功能：将读取斗地主房间聊天历史请求交给对应 DdzRoomActor 串行处理。
     */
    suspend fun callDdzRoomActorChatHistory(ddzRoomChatHistoryAsk: DdzRoomChatHistoryAsk): DdzRoomChatHistoryAnswer {
        return actorManagerService.callProto(DdzRoomActorId(ddzRoomChatHistoryAsk.roomId), ddzRoomChatHistoryAsk)
            ?: DdzRoomChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom))
                .build()
    }

    /*
     功能：将发送斗地主房间聊天消息请求交给对应 DdzRoomActor 串行处理。
     */
    suspend fun callDdzRoomActorChatSend(ddzRoomChatSendAsk: DdzRoomChatSendAsk): DdzRoomChatSendAnswer {
        return actorManagerService.callProto(DdzRoomActorId(ddzRoomChatSendAsk.roomId), ddzRoomChatSendAsk)
            ?: DdzRoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom))
                .build()
    }

    // ==================== DdzRoomActor 邮箱内同步处理入口 ====================

    /*
     功能：在 DdzRoomActor 邮箱内初始化三家座位、发牌并开启首轮叫分。
     */
    suspend fun handleDdzRoomCreate(
        ddzRoomActor: DdzRoomActor,
        ddzRoomCreateAsk: DdzRoomCreateAsk,
    ): DdzRoomCreateAnswer {
        return ddzRoomLifecycleManager.handleCreate(ddzRoomActor, ddzRoomCreateAsk)
    }

    /*
     功能：在 DdzRoomActor 邮箱内恢复重连玩家路由、解除托管并下发防透视全量快照。
     */
    fun handleDdzRoomPlayerReconnect(
        ddzRoomActor: DdzRoomActor,
        ddzRoomPlayerReconnectAsk: DdzRoomPlayerReconnectAsk,
    ): DdzRoomPlayerReconnectAnswer {
        return ddzRoomLifecycleManager.handleReconnect(ddzRoomActor, ddzRoomPlayerReconnectAsk)
    }

    /*
     功能：在 DdzRoomActor 邮箱内标记玩家离线并立即开启规则托管代打。
     */
    fun handleDdzRoomPlayerOffline(
        ddzRoomActor: DdzRoomActor,
        ddzRoomPlayerOfflineAsk: DdzRoomPlayerOfflineAsk,
    ): DdzRoomPlayerOfflineAnswer {
        return ddzRoomLifecycleManager.handleOffline(ddzRoomActor, ddzRoomPlayerOfflineAsk)
    }

    /*
     功能：在 DdzRoomActor 邮箱内校验并执行玩家叫分逻辑。
     */
    suspend fun handleDdzRoomBid(
        ddzRoomActor: DdzRoomActor,
        playerId: Long,
        ddzBidReq: DdzBidReq,
    ): DdzBidResp {
        return ddzRoomPlayManager.handleBid(ddzRoomActor, playerId, ddzBidReq)
    }

    /*
     功能：在 DdzRoomActor 邮箱内校验并执行玩家出牌逻辑。
     */
    suspend fun handleDdzRoomPlay(
        ddzRoomActor: DdzRoomActor,
        playerId: Long,
        ddzPlayReq: DdzPlayReq,
    ): DdzPlayResp {
        return ddzRoomPlayManager.handlePlay(ddzRoomActor, playerId, ddzPlayReq)
    }

    /*
     功能：在 DdzRoomActor 邮箱内校验并执行玩家不出/过牌逻辑。
     */
    fun handleDdzRoomPass(
        ddzRoomActor: DdzRoomActor,
        playerId: Long,
    ): DdzPassResp {
        return ddzRoomPlayManager.handlePass(ddzRoomActor, playerId)
    }

    /*
     功能：在 DdzRoomActor 邮箱内处理玩家手动开启或取消托管。
     */
    fun handleDdzRoomTrustee(
        state: DdzRoomActorState,
        playerId: Long,
        ddzTrusteeReq: DdzTrusteeReq,
    ): DdzTrusteeResp {
        return ddzRoomPlayManager.handleTrustee(state, playerId, ddzTrusteeReq)
    }

    /*
     功能：在 DdzRoomActor 邮箱内返回房间近期聊天记录。
     */
    fun handleDdzRoomChatHistory(state: DdzRoomActorState): ChatHistoryResp {
        return ddzRoomLifecycleManager.handleRoomChatHistory(state)
    }

    /*
     功能：在 DdzRoomActor 邮箱内校验并广播斗地主房间聊天消息。
     */
    fun handleDdzRoomChatSend(
        state: DdzRoomActorState,
        playerId: Long,
        chatSendReq: ChatSendReq,
    ): ChatSendResp {
        return ddzRoomLifecycleManager.handleRoomChatSend(state, playerId, chatSendReq)
    }

    /*
     功能：在 DdzRoomActor 邮箱内处理轮次倒计时超时或托管代打消息。
     */
    suspend fun handleDdzRoomTurnTimeout(
        ddzRoomActor: DdzRoomActor,
        turnSeq: Int,
    ) {
        ddzRoomTimerManager.handleTurnTimeout(ddzRoomActor, turnSeq)
    }

    /*
     功能：在 DdzRoomActor 邮箱内取消倒计时任务并关闭当前房间 Actor。
     */
    fun handleDdzRoomShutdown(ddzRoomActor: DdzRoomActor) {
        if (ddzRoomActor.hasState()) {
            ddzRoomActor.state.cancelTurnTimer()
        }
        ddzRoomActor.close()
    }
}
