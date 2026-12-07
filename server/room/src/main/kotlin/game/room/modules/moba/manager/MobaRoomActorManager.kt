package game.room.modules.moba.manager

import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.nacos.NodeId
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ChatHistoryResp
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.MobaFrameInputResp
import game.proto.MobaLoadProgressResp
import game.proto.MobaPickHeroResp
import game.proto.MobaReportResultResp
import game.proto.MobaStateHashResp
import game.proto.MobaSurrenderResp
import game.proto.MobaSyncFramesResp
import game.room.modules.moba.model.MobaRoomActorId
import game.room.modules.moba.model.MobaRoomActorState
import game.room.modules.moba.model.MobaSeatState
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
import game.rpc.proto.MobaRoomShutdownAsk
import game.rpc.proto.MobaRoomStateHashAnswer
import game.rpc.proto.MobaRoomStateHashAsk
import game.rpc.proto.MobaRoomSurrenderAnswer
import game.rpc.proto.MobaRoomSurrenderAsk
import game.rpc.proto.MobaRoomSyncFramesAnswer
import game.rpc.proto.MobaRoomSyncFramesAsk
import kotlin.random.Random

/*
 功能：MobaRoomActor 邮箱投递、房间初始化创建、停服关闭与各子管理器调度入口。
 */
object MobaRoomActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val mobaRoomPhaseManager: MobaRoomPhaseManager
        get() = SingletonFactory.getInst(MobaRoomPhaseManager::class.java)

    private val mobaLockstepTickManager: MobaLockstepTickManager
        get() = SingletonFactory.getInst(MobaLockstepTickManager::class.java)

    private val mobaReconnectManager: MobaReconnectManager
        get() = SingletonFactory.getInst(MobaReconnectManager::class.java)

    private val mobaConsensusManager: MobaConsensusManager
        get() = SingletonFactory.getInst(MobaConsensusManager::class.java)

    private val mobaReplayArchiveManager: MobaReplayArchiveManager
        get() = SingletonFactory.getInst(MobaReplayArchiveManager::class.java)

    private val mobaRoomBroadcastManager: MobaRoomBroadcastManager
        get() = SingletonFactory.getInst(MobaRoomBroadcastManager::class.java)

    /*
     功能：向 MobaRoomActor 投递创建房间消息并等待确认。
     */
    suspend fun callMobaRoomCreate(request: MobaRoomCreateAsk): MobaRoomCreateAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomCreateAnswer.newBuilder().setOk(false).setMessage("创建英雄峡谷房间失败").build()
    }

    /*
     功能：向 MobaRoomActor 投递盲选英雄请求。
     */
    suspend fun callMobaRoomPickHero(request: MobaRoomPickHeroAsk): MobaRoomPickHeroAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomPickHeroAnswer.newBuilder()
                .setResponse(MobaPickHeroResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递加载进度上报请求。
     */
    suspend fun callMobaRoomLoadProgress(request: MobaRoomLoadProgressAsk): MobaRoomLoadProgressAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomLoadProgressAnswer.newBuilder()
                .setResponse(MobaLoadProgressResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递局内帧同步指令请求。
     */
    suspend fun callMobaRoomFrameInput(request: MobaRoomFrameInputAsk): MobaRoomFrameInputAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomFrameInputAnswer.newBuilder()
                .setResponse(MobaFrameInputResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递状态哈希上报请求。
     */
    suspend fun callMobaRoomStateHash(request: MobaRoomStateHashAsk): MobaRoomStateHashAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomStateHashAnswer.newBuilder()
                .setResponse(MobaStateHashResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递历史稀疏帧分页拉取请求。
     */
    suspend fun callMobaRoomSyncFrames(request: MobaRoomSyncFramesAsk): MobaRoomSyncFramesAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomSyncFramesAnswer.newBuilder()
                .setResponse(MobaSyncFramesResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递投降或认输请求。
     */
    suspend fun callMobaRoomSurrender(request: MobaRoomSurrenderAsk): MobaRoomSurrenderAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomSurrenderAnswer.newBuilder()
                .setResponse(MobaSurrenderResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递客户端终局结果上报请求。
     */
    suspend fun callMobaRoomReportResult(request: MobaRoomReportResultAsk): MobaRoomReportResultAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomReportResultAnswer.newBuilder()
                .setResponse(MobaReportResultResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递玩家断线重连请求。
     */
    suspend fun callMobaRoomPlayerReconnect(request: MobaRoomPlayerReconnectAsk): MobaRoomPlayerReconnectAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomPlayerReconnectAnswer.newBuilder()
                .setOk(false)
                .setCode(ErrorCode.MobaRoomNotFound)
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递玩家离线通知。
     */
    suspend fun callMobaRoomPlayerOffline(request: MobaRoomPlayerOfflineAsk): MobaRoomPlayerOfflineAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomPlayerOfflineAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 MobaRoomActor 投递读取房间/队内聊天历史请求。
     */
    suspend fun callMobaRoomChatHistory(request: MobaRoomChatHistoryAsk): MobaRoomChatHistoryAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(request.channel).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递发送房间/队内聊天请求。
     */
    suspend fun callMobaRoomChatSend(request: MobaRoomChatSendAsk): MobaRoomChatSendAnswer {
        return actorManagerService.callProto(MobaRoomActorId(request.roomId), request)
            ?: MobaRoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
                .build()
    }

    /*
     功能：Room 停服时广播关闭全部 MobaRoomActor。
     */
    suspend fun callAllMobaRoomActorShutdown() {
        actorManagerService.finalizeProto(
            MobaRoomActorId::class,
            MobaRoomShutdownAsk.newBuilder().setReason("room_shutdown").build(),
        )
    }

    // ==================== Actor 邮箱内执行方法 ====================

    /*
     功能：在 MobaRoomActor 邮箱内初始化 10 席位状态、生成确定性随机种子并启动 25s 盲选阶段。
     */
    fun handleMobaRoomCreate(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomCreateAsk,
    ): MobaRoomCreateAnswer {
        if (request.seatsCount != 10) {
            return MobaRoomCreateAnswer.newBuilder()
                .setOk(false)
                .setMessage("英雄峡谷房间必须包含 10 个席位，当前=${request.seatsCount}")
                .build()
        }
        val seats = request.seatsList
            .sortedBy { it.seat }
            .map { seatInit ->
                MobaSeatState(
                    seat = seatInit.seat,
                    team = seatInit.team,
                    roleSlot = seatInit.roleSlot,
                    isBot = seatInit.isBot,
                    playerId = if (seatInit.isBot) 0L else seatInit.brief.playerId,
                    gameNodeId = if (seatInit.gameNodeId > 0) NodeId(seatInit.gameNodeId) else null,
                    brief = seatInit.brief,
                    online = true,
                )
            }
            .toMutableList()

        val matchSeed = Random.nextInt(1, Int.MAX_VALUE)
        val state = MobaRoomActorState(
            roomId = request.roomId,
            replayId = request.replayId,
            modeType = request.modeType,
            aiDifficulty = request.aiDifficulty,
            matchSeed = matchSeed,
            seats = seats,
            createdAtMs = GameClock.nowMillis(),
        )
        actor.state = state
        mobaRoomPhaseManager.enterHeroSelect(actor, state)
        return MobaRoomCreateAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理盲选英雄请求。
     */
    fun handleMobaRoomPickHero(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomPickHeroAsk,
    ): MobaRoomPickHeroAnswer {
        val resp = mobaRoomPhaseManager.handlePickHero(actor, actor.state, request.playerId, request.request)
        return MobaRoomPickHeroAnswer.newBuilder().setResponse(resp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理加载进度上报。
     */
    fun handleMobaRoomLoadProgress(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomLoadProgressAsk,
    ): MobaRoomLoadProgressAnswer {
        val resp = mobaRoomPhaseManager.handleLoadProgress(actor, actor.state, request.playerId, request.request)
        return MobaRoomLoadProgressAnswer.newBuilder().setResponse(resp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理选人或加载阶段超时。
     */
    fun handleMobaRoomPhaseTimeout(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        phaseSeq: Int,
    ) {
        if (!actor.hasState()) {
            return
        }
        mobaRoomPhaseManager.handlePhaseTimeout(actor, actor.state, phaseSeq)
    }

    /*
     功能：在 MobaRoomActor 邮箱内接收帧同步操作指令。
     */
    fun handleMobaRoomFrameInput(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomFrameInputAsk,
    ): MobaRoomFrameInputAnswer {
        val resp = mobaLockstepTickManager.handleSubmitFrameInput(actor.state, request.playerId, request.request)
        return MobaRoomFrameInputAnswer.newBuilder().setResponse(resp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内执行 20Hz 单拍逻辑封帧与聚包广播。
     */
    suspend fun handleMobaRoomLockstepTick(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        tickSeq: Long,
    ) {
        mobaLockstepTickManager.handleTick(actor, tickSeq)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理状态哈希上报。
     */
    fun handleMobaRoomStateHash(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomStateHashAsk,
    ): MobaRoomStateHashAnswer {
        val resp = mobaConsensusManager.handleStateHash(actor.state, request.playerId, request.request)
        return MobaRoomStateHashAnswer.newBuilder().setResponse(resp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理历史稀疏帧分页拉取。
     */
    fun handleMobaRoomSyncFrames(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomSyncFramesAsk,
    ): MobaRoomSyncFramesAnswer {
        val resp = mobaReconnectManager.handleSyncFrames(actor.state, request.playerId, request.request)
        return MobaRoomSyncFramesAnswer.newBuilder().setResponse(resp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理投降或认输请求。
     */
    suspend fun handleMobaRoomSurrender(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomSurrenderAsk,
    ): MobaRoomSurrenderAnswer {
        val resp = mobaConsensusManager.handleSurrender(actor, actor.state, request.playerId, request.request)
        return MobaRoomSurrenderAnswer.newBuilder().setResponse(resp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理客户端终局结果上报。
     */
    suspend fun handleMobaRoomReportResult(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomReportResultAsk,
    ): MobaRoomReportResultAnswer {
        val resp = mobaConsensusManager.handleReportResult(actor, actor.state, request.playerId, request.request)
        return MobaRoomReportResultAnswer.newBuilder().setResponse(resp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理多端终局投票汇总窗口到期。
     */
    suspend fun handleMobaRoomResultWindowTimeout(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
    ) {
        if (!actor.hasState()) {
            return
        }
        mobaConsensusManager.handleResultWindowTimeout(actor, actor.state)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理玩家断线重连。
     */
    fun handleMobaRoomPlayerReconnect(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomPlayerReconnectAsk,
    ): MobaRoomPlayerReconnectAnswer {
        val ok = mobaReconnectManager.handlePlayerReconnect(
            actor.state,
            request.playerId,
            NodeId(request.newGameNodeId),
            request.latestBrief,
        )
        return MobaRoomPlayerReconnectAnswer.newBuilder()
            .setOk(ok)
            .setCode(if (ok) ErrorCode.ErrOk else ErrorCode.MobaRoomNotFound)
            .build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理玩家断线离线通知。
     */
    fun handleMobaRoomPlayerOffline(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomPlayerOfflineAsk,
    ): MobaRoomPlayerOfflineAnswer {
        val ok = mobaReconnectManager.handlePlayerOffline(actor.state, request.playerId)
        return MobaRoomPlayerOfflineAnswer.newBuilder().setOk(ok).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内读取房间或队内聊天历史。
     */
    fun handleMobaRoomChatHistory(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomChatHistoryAsk,
    ): MobaRoomChatHistoryAnswer {
        val resp = mobaRoomBroadcastManager.handleChatHistory(actor.state, request.playerId, request.channel)
        return MobaRoomChatHistoryAnswer.newBuilder().setResponse(resp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内发送房间或队内聊天。
     */
    fun handleMobaRoomChatSend(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        request: MobaRoomChatSendAsk,
    ): MobaRoomChatSendAnswer {
        val resp = mobaRoomBroadcastManager.handleChatSend(actor.state, request.playerId, request.request)
        return MobaRoomChatSendAnswer.newBuilder().setResponse(resp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理 Room 停服关闭。
     */
    suspend fun handleMobaRoomShutdown(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        reason: String,
    ) {
        if (!actor.hasState()) {
            actor.close()
            return
        }
        mobaReplayArchiveManager.handleRoomShutdown(actor, actor.state, reason)
    }
}
