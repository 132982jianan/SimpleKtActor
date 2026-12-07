package game.room.modules.moba

import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.room.modules.moba.manager.MobaRoomActorManager
import game.room.modules.moba.model.MobaRoomActorId
import game.room.modules.moba.model.MobaRoomActorState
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
import game.rpc.proto.MobaRoomStateHashAnswer
import game.rpc.proto.MobaRoomStateHashAsk
import game.rpc.proto.MobaRoomSurrenderAnswer
import game.rpc.proto.MobaRoomSurrenderAsk
import game.rpc.proto.MobaRoomSyncFramesAnswer
import game.rpc.proto.MobaRoomSyncFramesAsk

/*
 功能：Room 节点 5v5 英雄峡谷（MOBA）领域唯一对外服务入口。
 */
object MobaRoomService : IService {
    private val mobaRoomActorManager: MobaRoomActorManager
        get() = SingletonFactory.getInst(MobaRoomActorManager::class.java)

    /*
     功能：向指定房间 Actor 投递创建房间请求。
     */
    suspend fun callMobaRoomCreate(request: MobaRoomCreateAsk): MobaRoomCreateAnswer {
        return mobaRoomActorManager.callMobaRoomCreate(request)
    }

    /*
     功能：向指定房间 Actor 投递盲选英雄请求。
     */
    suspend fun callMobaRoomPickHero(request: MobaRoomPickHeroAsk): MobaRoomPickHeroAnswer {
        return mobaRoomActorManager.callMobaRoomPickHero(request)
    }

    /*
     功能：向指定房间 Actor 投递 3D 加载进度上报请求。
     */
    suspend fun callMobaRoomLoadProgress(request: MobaRoomLoadProgressAsk): MobaRoomLoadProgressAnswer {
        return mobaRoomActorManager.callMobaRoomLoadProgress(request)
    }

    /*
     功能：向指定房间 Actor 投递帧同步操作指令请求。
     */
    suspend fun callMobaRoomFrameInput(request: MobaRoomFrameInputAsk): MobaRoomFrameInputAnswer {
        return mobaRoomActorManager.callMobaRoomFrameInput(request)
    }

    /*
     功能：向指定房间 Actor 投递状态哈希抽检请求。
     */
    suspend fun callMobaRoomStateHash(request: MobaRoomStateHashAsk): MobaRoomStateHashAnswer {
        return mobaRoomActorManager.callMobaRoomStateHash(request)
    }

    /*
     功能：向指定房间 Actor 投递历史稀疏帧拉取请求。
     */
    suspend fun callMobaRoomSyncFrames(request: MobaRoomSyncFramesAsk): MobaRoomSyncFramesAnswer {
        return mobaRoomActorManager.callMobaRoomSyncFrames(request)
    }

    /*
     功能：向指定房间 Actor 投递投降或认输请求。
     */
    suspend fun callMobaRoomSurrender(request: MobaRoomSurrenderAsk): MobaRoomSurrenderAnswer {
        return mobaRoomActorManager.callMobaRoomSurrender(request)
    }

    /*
     功能：向指定房间 Actor 投递客户端终局结果上报请求。
     */
    suspend fun callMobaRoomReportResult(request: MobaRoomReportResultAsk): MobaRoomReportResultAnswer {
        return mobaRoomActorManager.callMobaRoomReportResult(request)
    }

    /*
     功能：向指定房间 Actor 投递断线重连请求。
     */
    suspend fun callMobaRoomPlayerReconnect(request: MobaRoomPlayerReconnectAsk): MobaRoomPlayerReconnectAnswer {
        return mobaRoomActorManager.callMobaRoomPlayerReconnect(request)
    }

    /*
     功能：向指定房间 Actor 投递玩家离线通知。
     */
    suspend fun callMobaRoomPlayerOffline(request: MobaRoomPlayerOfflineAsk): MobaRoomPlayerOfflineAnswer {
        return mobaRoomActorManager.callMobaRoomPlayerOffline(request)
    }

    /*
     功能：向指定房间 Actor 投递读取聊天历史请求。
     */
    suspend fun callMobaRoomChatHistory(request: MobaRoomChatHistoryAsk): MobaRoomChatHistoryAnswer {
        return mobaRoomActorManager.callMobaRoomChatHistory(request)
    }

    /*
     功能：向指定房间 Actor 投递发送聊天消息请求。
     */
    suspend fun callMobaRoomChatSend(request: MobaRoomChatSendAsk): MobaRoomChatSendAnswer {
        return mobaRoomActorManager.callMobaRoomChatSend(request)
    }

    /*
     功能：Room 停服时关闭全部活跃 MobaRoomActor。
     */
    suspend fun callAllMobaRoomActorShutdown() {
        mobaRoomActorManager.callAllMobaRoomActorShutdown()
    }

    // ==================== Actor 邮箱内部委托 ====================

    /*
     功能：在 MobaRoomActor 邮箱内初始化新建英雄峡谷房间。
     */
    fun handleMobaRoomCreate(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomCreateAsk,
    ): MobaRoomCreateAnswer {
        return mobaRoomActorManager.handleMobaRoomCreate(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理盲选英雄请求。
     */
    fun handleMobaRoomPickHero(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomPickHeroAsk,
    ): MobaRoomPickHeroAnswer {
        return mobaRoomActorManager.handleMobaRoomPickHero(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理加载进度上报。
     */
    fun handleMobaRoomLoadProgress(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomLoadProgressAsk,
    ): MobaRoomLoadProgressAnswer {
        return mobaRoomActorManager.handleMobaRoomLoadProgress(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理阶段超时调度。
     */
    fun handleMobaRoomPhaseTimeout(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        phaseSeq: Int,
    ) {
        mobaRoomActorManager.handleMobaRoomPhaseTimeout(actor, phaseSeq)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理局内帧指令提交。
     */
    fun handleMobaRoomFrameInput(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomFrameInputAsk,
    ): MobaRoomFrameInputAnswer {
        return mobaRoomActorManager.handleMobaRoomFrameInput(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内执行 20Hz 封帧节拍。
     */
    suspend fun handleMobaRoomLockstepTick(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        tickSeq: Long,
    ) {
        mobaRoomActorManager.handleMobaRoomLockstepTick(actor, tickSeq)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理状态哈希抽检。
     */
    fun handleMobaRoomStateHash(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomStateHashAsk,
    ): MobaRoomStateHashAnswer {
        return mobaRoomActorManager.handleMobaRoomStateHash(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理历史稀疏帧分页拉取。
     */
    fun handleMobaRoomSyncFrames(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomSyncFramesAsk,
    ): MobaRoomSyncFramesAnswer {
        return mobaRoomActorManager.handleMobaRoomSyncFrames(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理投降或认输。
     */
    suspend fun handleMobaRoomSurrender(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomSurrenderAsk,
    ): MobaRoomSurrenderAnswer {
        return mobaRoomActorManager.handleMobaRoomSurrender(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理客户端终局结果上报。
     */
    suspend fun handleMobaRoomReportResult(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomReportResultAsk,
    ): MobaRoomReportResultAnswer {
        return mobaRoomActorManager.handleMobaRoomReportResult(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理终局结果汇总窗超时。
     */
    suspend fun handleMobaRoomResultWindowTimeout(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
    ) {
        mobaRoomActorManager.handleMobaRoomResultWindowTimeout(actor)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理玩家断线重连。
     */
    fun handleMobaRoomPlayerReconnect(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomPlayerReconnectAsk,
    ): MobaRoomPlayerReconnectAnswer {
        return mobaRoomActorManager.handleMobaRoomPlayerReconnect(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理玩家断线通知。
     */
    fun handleMobaRoomPlayerOffline(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomPlayerOfflineAsk,
    ): MobaRoomPlayerOfflineAnswer {
        return mobaRoomActorManager.handleMobaRoomPlayerOffline(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理房间/队内聊天历史查询。
     */
    fun handleMobaRoomChatHistory(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomChatHistoryAsk,
    ): MobaRoomChatHistoryAnswer {
        return mobaRoomActorManager.handleMobaRoomChatHistory(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理房间/队内聊天发送。
     */
    fun handleMobaRoomChatSend(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomChatSendAsk,
    ): MobaRoomChatSendAnswer {
        return mobaRoomActorManager.handleMobaRoomChatSend(actor, request)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理 Room 停服安全清理。
     */
    suspend fun handleMobaRoomShutdown(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        reason: String,
    ) {
        mobaRoomActorManager.handleMobaRoomShutdown(actor, reason)
    }
}
