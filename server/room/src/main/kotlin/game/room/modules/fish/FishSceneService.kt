package game.room.modules.fish

import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.FishFireReq
import game.proto.FishFireResp
import game.proto.FishSwitchCannonReq
import game.proto.FishSwitchCannonResp
import game.room.modules.fish.manager.FishCombatManager
import game.room.modules.fish.manager.FishSceneActorManager
import game.room.modules.fish.manager.FishSceneBroadcastManager
import game.room.modules.fish.manager.FishSceneLifecycleManager
import game.room.modules.fish.manager.FishSceneTickManager
import game.room.modules.fish.model.FishSceneActorId
import game.room.modules.fish.model.FishSceneActorState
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

/*
 功能：Room 节点多人在线捕鱼领域唯一对外服务入口（封装 FishSceneActor 投递与邮箱内串行处理）。
 */
object FishSceneService : IService {
    private val fishSceneActorManager: FishSceneActorManager
        get() = SingletonFactory.getInst(FishSceneActorManager::class.java)

    private val fishSceneLifecycleManager: FishSceneLifecycleManager
        get() = SingletonFactory.getInst(FishSceneLifecycleManager::class.java)

    private val fishCombatManager: FishCombatManager
        get() = SingletonFactory.getInst(FishCombatManager::class.java)

    private val fishSceneTickManager: FishSceneTickManager
        get() = SingletonFactory.getInst(FishSceneTickManager::class.java)

    private val fishSceneBroadcastManager: FishSceneBroadcastManager
        get() = SingletonFactory.getInst(FishSceneBroadcastManager::class.java)

    // ==================== 外部 gRPC / 停服投递入口 ====================

    /*
     功能：向 FishSceneActor 投递创建纯内存捕鱼房间请求。
     */
    suspend fun callFishSceneCreate(request: FishRoomCreateAsk): FishRoomCreateAnswer {
        return fishSceneActorManager.callFishSceneActorCreate(request)
    }

    /*
     功能：向 FishSceneActor 投递玩家以观战态进房请求。
     */
    suspend fun callFishSceneJoin(request: FishRoomJoinAsk): FishRoomJoinAnswer {
        return fishSceneActorManager.callFishSceneActorJoin(request)
    }

    /*
     功能：向 FishSceneActor 投递玩家离开房间请求。
     */
    suspend fun callFishSceneLeave(request: FishRoomLeaveAsk): FishRoomLeaveAnswer {
        return fishSceneActorManager.callFishSceneActorLeave(request)
    }

    /*
     功能：向 FishSceneActor 投递玩家断线重连请求。
     */
    suspend fun callFishSceneReconnect(request: FishRoomPlayerReconnectAsk): FishRoomPlayerReconnectAnswer {
        return fishSceneActorManager.callFishSceneActorReconnect(request)
    }

    /*
     功能：向 FishSceneActor 投递玩家断线事件。
     */
    suspend fun callFishSceneOffline(request: FishRoomPlayerOfflineAsk): FishRoomPlayerOfflineAnswer {
        return fishSceneActorManager.callFishSceneActorOffline(request)
    }

    /*
     功能：向 FishSceneActor 投递玩家入座或换座请求。
     */
    suspend fun callFishSceneSitDown(request: FishRoomSitDownAsk): FishRoomSitDownAnswer {
        return fishSceneActorManager.callFishSceneActorSitDown(request)
    }

    /*
     功能：向 FishSceneActor 投递玩家主动离座转为观战请求。
     */
    suspend fun callFishSceneStandUp(request: FishRoomStandUpAsk): FishRoomStandUpAnswer {
        return fishSceneActorManager.callFishSceneActorStandUp(request)
    }

    /*
     功能：向 FishSceneActor 投递切换炮台倍率请求。
     */
    suspend fun callFishSceneSwitchCannon(request: FishRoomSwitchCannonAsk): FishRoomSwitchCannonAnswer {
        return fishSceneActorManager.callFishSceneActorSwitchCannon(request)
    }

    /*
     功能：向 FishSceneActor 投递发射炮弹请求。
     */
    suspend fun callFishSceneFire(request: FishRoomFireAsk): FishRoomFireAnswer {
        return fishSceneActorManager.callFishSceneActorFire(request)
    }

    /*
     功能：向 FishSceneActor 投递房内购弹直充座位弹夹请求。
     */
    suspend fun callFishSceneAddSeatBullets(request: FishRoomAddSeatBulletsAsk): FishRoomAddSeatBulletsAnswer {
        return fishSceneActorManager.callFishSceneActorAddSeatBullets(request)
    }

    /*
     功能：向 FishSceneActor 投递读取捕鱼房间聊天历史请求。
     */
    suspend fun callFishSceneChatHistory(request: FishRoomChatHistoryAsk): FishRoomChatHistoryAnswer {
        return fishSceneActorManager.callFishSceneActorChatHistory(request)
    }

    /*
     功能：向 FishSceneActor 投递发送捕鱼房间聊天请求。
     */
    suspend fun callFishSceneChatSend(request: FishRoomChatSendAsk): FishRoomChatSendAnswer {
        return fishSceneActorManager.callFishSceneActorChatSend(request)
    }

    /*
     功能：优雅停服时同步结清并关闭本节点全部捕鱼场景 Actor。
     */
    suspend fun callAllFishSceneShutdown() {
        fishSceneActorManager.callAllFishSceneActorShutdown()
    }

    // ==================== Actor 邮箱内串行处理入口 ====================

    /*
     功能：在 FishSceneActor 邮箱内创建房间并启动 20Hz Tick。
     */
    fun handleFishSceneCreate(
        actor: Actor<FishSceneActorId, FishSceneActorState>,
        request: FishRoomCreateAsk,
    ): FishRoomCreateAnswer {
        return fishSceneLifecycleManager.handleCreate(actor, request)
    }

    /*
     功能：在 FishSceneActor 邮箱内处理玩家加入观战。
     */
    fun handleFishSceneJoin(
        state: FishSceneActorState,
        request: FishRoomJoinAsk,
    ): FishRoomJoinAnswer {
        return fishSceneLifecycleManager.handleJoin(state, request)
    }

    /*
     功能：在 FishSceneActor 邮箱内处理玩家离房。
     */
    fun handleFishSceneLeave(
        state: FishSceneActorState,
        request: FishRoomLeaveAsk,
    ): FishRoomLeaveAnswer {
        return fishSceneLifecycleManager.handleLeave(state, request)
    }

    /*
     功能：在 FishSceneActor 邮箱内处理玩家入座或换座。
     */
    fun handleFishSceneSitDown(
        state: FishSceneActorState,
        request: FishRoomSitDownAsk,
    ): FishRoomSitDownAnswer {
        return fishSceneLifecycleManager.handleSitDown(state, request)
    }

    /*
     功能：在 FishSceneActor 邮箱内处理玩家主动离座转为观战。
     */
    fun handleFishSceneStandUp(
        state: FishSceneActorState,
        request: FishRoomStandUpAsk,
    ): FishRoomStandUpAnswer {
        return fishSceneLifecycleManager.handleStandUp(state, request)
    }

    /*
     功能：在 FishSceneActor 邮箱内处理切换炮台倍率。
     */
    fun handleFishSceneSwitchCannon(
        state: FishSceneActorState,
        playerId: Long,
        request: FishSwitchCannonReq,
    ): FishSwitchCannonResp {
        return fishCombatManager.handleSwitchCannon(state, playerId, request)
    }

    /*
     功能：在 FishSceneActor 邮箱内处理发射炮弹。
     */
    fun handleFishSceneFire(
        state: FishSceneActorState,
        playerId: Long,
        request: FishFireReq,
    ): FishFireResp {
        return fishCombatManager.handleFire(state, playerId, request)
    }

    /*
     功能：在 FishSceneActor 邮箱内处理房内购弹直充座位弹夹。
     */
    fun handleFishSceneAddSeatBullets(
        state: FishSceneActorState,
        request: FishRoomAddSeatBulletsAsk,
    ): FishRoomAddSeatBulletsAnswer {
        return fishSceneLifecycleManager.handleAddSeatBullets(state, request)
    }

    /*
     功能：在 FishSceneActor 邮箱内处理玩家断线重连。
     */
    fun handleFishSceneReconnect(
        state: FishSceneActorState,
        request: FishRoomPlayerReconnectAsk,
    ): FishRoomPlayerReconnectAnswer {
        return fishSceneLifecycleManager.handlePlayerReconnect(state, request)
    }

    /*
     功能：在 FishSceneActor 邮箱内处理玩家断线事件。
     */
    fun handleFishSceneOffline(
        state: FishSceneActorState,
        request: FishRoomPlayerOfflineAsk,
    ): FishRoomPlayerOfflineAnswer {
        return fishSceneLifecycleManager.handlePlayerOffline(state, request)
    }

    /*
     功能：在 FishSceneActor 邮箱内执行单拍 20Hz 权威模拟与回收巡检。
     */
    fun handleFishSceneTick(
        actor: Actor<FishSceneActorId, FishSceneActorState>,
        tickSeq: Long,
    ) {
        fishSceneTickManager.handleTick(actor, tickSeq)
    }

    /*
     功能：在 FishSceneActor 邮箱内读取房间近期聊天历史。
     */
    fun handleFishSceneChatHistory(state: FishSceneActorState): ChatHistoryResp {
        return fishSceneBroadcastManager.handleChatHistory(state)
    }

    /*
     功能：在 FishSceneActor 邮箱内处理发送房间聊天消息。
     */
    fun handleFishSceneChatSend(
        state: FishSceneActorState,
        playerId: Long,
        request: ChatSendReq,
    ): ChatSendResp {
        return fishSceneBroadcastManager.handleChatSend(state, playerId, request)
    }

    /*
     功能：在 FishSceneActor 邮箱内执行停服全量结清并销毁 Actor。
     */
    suspend fun handleFishSceneShutdown(actor: Actor<FishSceneActorId, FishSceneActorState>) {
        fishSceneLifecycleManager.handleShutdown(actor)
    }
}
