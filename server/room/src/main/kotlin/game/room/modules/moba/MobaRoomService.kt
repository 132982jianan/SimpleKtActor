package game.room.modules.moba

import game.room.modules.moba.actor.MobaRoomActor
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.room.modules.moba.manager.MobaRoomActorManager
import game.room.modules.moba.actor.MobaRoomActorId
import game.room.modules.moba.actor.MobaRoomActorState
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
    suspend fun callMobaRoomCreate(mobaRoomCreateAsk: MobaRoomCreateAsk): MobaRoomCreateAnswer {
        return mobaRoomActorManager.callMobaRoomCreate(mobaRoomCreateAsk)
    }

    /*
     功能：向指定房间 Actor 投递盲选英雄请求。
     */
    suspend fun callMobaRoomPickHero(mobaRoomPickHeroAsk: MobaRoomPickHeroAsk): MobaRoomPickHeroAnswer {
        return mobaRoomActorManager.callMobaRoomPickHero(mobaRoomPickHeroAsk)
    }

    /*
     功能：向指定房间 Actor 投递 3D 加载进度上报请求。
     */
    suspend fun callMobaRoomLoadProgress(mobaRoomLoadProgressAsk: MobaRoomLoadProgressAsk): MobaRoomLoadProgressAnswer {
        return mobaRoomActorManager.callMobaRoomLoadProgress(mobaRoomLoadProgressAsk)
    }

    /*
     功能：向指定房间 Actor 投递帧同步操作指令请求。
     */
    suspend fun callMobaRoomFrameInput(mobaRoomFrameInputAsk: MobaRoomFrameInputAsk): MobaRoomFrameInputAnswer {
        return mobaRoomActorManager.callMobaRoomFrameInput(mobaRoomFrameInputAsk)
    }

    /*
     功能：向指定房间 Actor 投递状态哈希抽检请求。
     */
    suspend fun callMobaRoomStateHash(mobaRoomStateHashAsk: MobaRoomStateHashAsk): MobaRoomStateHashAnswer {
        return mobaRoomActorManager.callMobaRoomStateHash(mobaRoomStateHashAsk)
    }

    /*
     功能：向指定房间 Actor 投递历史稀疏帧拉取请求。
     */
    suspend fun callMobaRoomSyncFrames(mobaRoomSyncFramesAsk: MobaRoomSyncFramesAsk): MobaRoomSyncFramesAnswer {
        return mobaRoomActorManager.callMobaRoomSyncFrames(mobaRoomSyncFramesAsk)
    }

    /*
     功能：向指定房间 Actor 投递投降或认输请求。
     */
    suspend fun callMobaRoomSurrender(mobaRoomSurrenderAsk: MobaRoomSurrenderAsk): MobaRoomSurrenderAnswer {
        return mobaRoomActorManager.callMobaRoomSurrender(mobaRoomSurrenderAsk)
    }

    /*
     功能：向指定房间 Actor 投递客户端终局结果上报请求。
     */
    suspend fun callMobaRoomReportResult(mobaRoomReportResultAsk: MobaRoomReportResultAsk): MobaRoomReportResultAnswer {
        return mobaRoomActorManager.callMobaRoomReportResult(mobaRoomReportResultAsk)
    }

    /*
     功能：向指定房间 Actor 投递断线重连请求。
     */
    suspend fun callMobaRoomPlayerReconnect(mobaRoomPlayerReconnectAsk: MobaRoomPlayerReconnectAsk): MobaRoomPlayerReconnectAnswer {
        return mobaRoomActorManager.callMobaRoomPlayerReconnect(mobaRoomPlayerReconnectAsk)
    }

    /*
     功能：向指定房间 Actor 投递玩家离线通知。
     */
    suspend fun callMobaRoomPlayerOffline(mobaRoomPlayerOfflineAsk: MobaRoomPlayerOfflineAsk): MobaRoomPlayerOfflineAnswer {
        return mobaRoomActorManager.callMobaRoomPlayerOffline(mobaRoomPlayerOfflineAsk)
    }

    /*
     功能：向指定房间 Actor 投递读取聊天历史请求。
     */
    suspend fun callMobaRoomChatHistory(mobaRoomChatHistoryAsk: MobaRoomChatHistoryAsk): MobaRoomChatHistoryAnswer {
        return mobaRoomActorManager.callMobaRoomChatHistory(mobaRoomChatHistoryAsk)
    }

    /*
     功能：向指定房间 Actor 投递发送聊天消息请求。
     */
    suspend fun callMobaRoomChatSend(mobaRoomChatSendAsk: MobaRoomChatSendAsk): MobaRoomChatSendAnswer {
        return mobaRoomActorManager.callMobaRoomChatSend(mobaRoomChatSendAsk)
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
        mobaRoomActor: MobaRoomActor,
        mobaRoomCreateAsk: MobaRoomCreateAsk,
    ): MobaRoomCreateAnswer {
        return mobaRoomActorManager.handleMobaRoomCreate(mobaRoomActor, mobaRoomCreateAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理盲选英雄请求。
     */
    fun handleMobaRoomPickHero(
        mobaRoomActor: MobaRoomActor,
        mobaRoomPickHeroAsk: MobaRoomPickHeroAsk,
    ): MobaRoomPickHeroAnswer {
        return mobaRoomActorManager.handleMobaRoomPickHero(mobaRoomActor, mobaRoomPickHeroAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理加载进度上报。
     */
    fun handleMobaRoomLoadProgress(
        mobaRoomActor: MobaRoomActor,
        mobaRoomLoadProgressAsk: MobaRoomLoadProgressAsk,
    ): MobaRoomLoadProgressAnswer {
        return mobaRoomActorManager.handleMobaRoomLoadProgress(mobaRoomActor, mobaRoomLoadProgressAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理阶段超时调度。
     */
    fun handleMobaRoomPhaseTimeout(
        mobaRoomActor: MobaRoomActor,
        phaseSeq: Int,
    ) {
        mobaRoomActorManager.handleMobaRoomPhaseTimeout(mobaRoomActor, phaseSeq)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理局内帧指令提交。
     */
    fun handleMobaRoomFrameInput(
        mobaRoomActor: MobaRoomActor,
        mobaRoomFrameInputAsk: MobaRoomFrameInputAsk,
    ): MobaRoomFrameInputAnswer {
        return mobaRoomActorManager.handleMobaRoomFrameInput(mobaRoomActor, mobaRoomFrameInputAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内执行 20Hz 封帧节拍。
     */
    suspend fun handleMobaRoomLockstepTick(
        mobaRoomActor: MobaRoomActor,
        tickSeq: Long,
    ) {
        mobaRoomActorManager.handleMobaRoomLockstepTick(mobaRoomActor, tickSeq)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理状态哈希抽检。
     */
    fun handleMobaRoomStateHash(
        mobaRoomActor: MobaRoomActor,
        mobaRoomStateHashAsk: MobaRoomStateHashAsk,
    ): MobaRoomStateHashAnswer {
        return mobaRoomActorManager.handleMobaRoomStateHash(mobaRoomActor, mobaRoomStateHashAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理历史稀疏帧分页拉取。
     */
    fun handleMobaRoomSyncFrames(
        mobaRoomActor: MobaRoomActor,
        mobaRoomSyncFramesAsk: MobaRoomSyncFramesAsk,
    ): MobaRoomSyncFramesAnswer {
        return mobaRoomActorManager.handleMobaRoomSyncFrames(mobaRoomActor, mobaRoomSyncFramesAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理投降或认输。
     */
    suspend fun handleMobaRoomSurrender(
        mobaRoomActor: MobaRoomActor,
        mobaRoomSurrenderAsk: MobaRoomSurrenderAsk,
    ): MobaRoomSurrenderAnswer {
        return mobaRoomActorManager.handleMobaRoomSurrender(mobaRoomActor, mobaRoomSurrenderAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理客户端终局结果上报。
     */
    suspend fun handleMobaRoomReportResult(
        mobaRoomActor: MobaRoomActor,
        mobaRoomReportResultAsk: MobaRoomReportResultAsk,
    ): MobaRoomReportResultAnswer {
        return mobaRoomActorManager.handleMobaRoomReportResult(mobaRoomActor, mobaRoomReportResultAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理终局结果汇总窗超时。
     */
    suspend fun handleMobaRoomResultWindowTimeout(
        mobaRoomActor: MobaRoomActor,
    ) {
        mobaRoomActorManager.handleMobaRoomResultWindowTimeout(mobaRoomActor)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理玩家断线重连。
     */
    fun handleMobaRoomPlayerReconnect(
        mobaRoomActor: MobaRoomActor,
        mobaRoomPlayerReconnectAsk: MobaRoomPlayerReconnectAsk,
    ): MobaRoomPlayerReconnectAnswer {
        return mobaRoomActorManager.handleMobaRoomPlayerReconnect(mobaRoomActor, mobaRoomPlayerReconnectAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理玩家断线通知。
     */
    fun handleMobaRoomPlayerOffline(
        mobaRoomActor: MobaRoomActor,
        mobaRoomPlayerOfflineAsk: MobaRoomPlayerOfflineAsk,
    ): MobaRoomPlayerOfflineAnswer {
        return mobaRoomActorManager.handleMobaRoomPlayerOffline(mobaRoomActor, mobaRoomPlayerOfflineAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理房间/队内聊天历史查询。
     */
    fun handleMobaRoomChatHistory(
        mobaRoomActor: MobaRoomActor,
        mobaRoomChatHistoryAsk: MobaRoomChatHistoryAsk,
    ): MobaRoomChatHistoryAnswer {
        return mobaRoomActorManager.handleMobaRoomChatHistory(mobaRoomActor, mobaRoomChatHistoryAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理房间/队内聊天发送。
     */
    fun handleMobaRoomChatSend(
        mobaRoomActor: MobaRoomActor,
        mobaRoomChatSendAsk: MobaRoomChatSendAsk,
    ): MobaRoomChatSendAnswer {
        return mobaRoomActorManager.handleMobaRoomChatSend(mobaRoomActor, mobaRoomChatSendAsk)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理 Room 停服安全清理。
     */
    suspend fun handleMobaRoomShutdown(
        mobaRoomActor: MobaRoomActor,
        reason: String,
    ) {
        mobaRoomActorManager.handleMobaRoomShutdown(mobaRoomActor, reason)
    }
}
