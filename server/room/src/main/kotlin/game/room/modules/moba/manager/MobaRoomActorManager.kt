package game.room.modules.moba.manager

import game.room.modules.moba.actor.MobaRoomActor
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
import game.room.modules.moba.actor.MobaRoomActorId
import game.room.modules.moba.actor.MobaRoomActorState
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
    suspend fun callMobaRoomCreate(mobaRoomCreateAsk: MobaRoomCreateAsk): MobaRoomCreateAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomCreateAsk.roomId), mobaRoomCreateAsk)
            ?: MobaRoomCreateAnswer.newBuilder().setOk(false).setMessage("创建英雄峡谷房间失败").build()
    }

    /*
     功能：向 MobaRoomActor 投递盲选英雄请求。
     */
    suspend fun callMobaRoomPickHero(mobaRoomPickHeroAsk: MobaRoomPickHeroAsk): MobaRoomPickHeroAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomPickHeroAsk.roomId), mobaRoomPickHeroAsk)
            ?: MobaRoomPickHeroAnswer.newBuilder()
                .setResponse(MobaPickHeroResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递加载进度上报请求。
     */
    suspend fun callMobaRoomLoadProgress(mobaRoomLoadProgressAsk: MobaRoomLoadProgressAsk): MobaRoomLoadProgressAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomLoadProgressAsk.roomId), mobaRoomLoadProgressAsk)
            ?: MobaRoomLoadProgressAnswer.newBuilder()
                .setResponse(MobaLoadProgressResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递局内帧同步指令请求。
     */
    suspend fun callMobaRoomFrameInput(mobaRoomFrameInputAsk: MobaRoomFrameInputAsk): MobaRoomFrameInputAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomFrameInputAsk.roomId), mobaRoomFrameInputAsk)
            ?: MobaRoomFrameInputAnswer.newBuilder()
                .setResponse(MobaFrameInputResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递状态哈希上报请求。
     */
    suspend fun callMobaRoomStateHash(mobaRoomStateHashAsk: MobaRoomStateHashAsk): MobaRoomStateHashAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomStateHashAsk.roomId), mobaRoomStateHashAsk)
            ?: MobaRoomStateHashAnswer.newBuilder()
                .setResponse(MobaStateHashResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递历史稀疏帧分页拉取请求。
     */
    suspend fun callMobaRoomSyncFrames(mobaRoomSyncFramesAsk: MobaRoomSyncFramesAsk): MobaRoomSyncFramesAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomSyncFramesAsk.roomId), mobaRoomSyncFramesAsk)
            ?: MobaRoomSyncFramesAnswer.newBuilder()
                .setResponse(MobaSyncFramesResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递投降或认输请求。
     */
    suspend fun callMobaRoomSurrender(mobaRoomSurrenderAsk: MobaRoomSurrenderAsk): MobaRoomSurrenderAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomSurrenderAsk.roomId), mobaRoomSurrenderAsk)
            ?: MobaRoomSurrenderAnswer.newBuilder()
                .setResponse(MobaSurrenderResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递客户端终局结果上报请求。
     */
    suspend fun callMobaRoomReportResult(mobaRoomReportResultAsk: MobaRoomReportResultAsk): MobaRoomReportResultAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomReportResultAsk.roomId), mobaRoomReportResultAsk)
            ?: MobaRoomReportResultAnswer.newBuilder()
                .setResponse(MobaReportResultResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递玩家断线重连请求。
     */
    suspend fun callMobaRoomPlayerReconnect(mobaRoomPlayerReconnectAsk: MobaRoomPlayerReconnectAsk): MobaRoomPlayerReconnectAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomPlayerReconnectAsk.roomId), mobaRoomPlayerReconnectAsk)
            ?: MobaRoomPlayerReconnectAnswer.newBuilder()
                .setOk(false)
                .setCode(ErrorCode.MobaRoomNotFound)
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递玩家离线通知。
     */
    suspend fun callMobaRoomPlayerOffline(mobaRoomPlayerOfflineAsk: MobaRoomPlayerOfflineAsk): MobaRoomPlayerOfflineAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomPlayerOfflineAsk.roomId), mobaRoomPlayerOfflineAsk)
            ?: MobaRoomPlayerOfflineAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 MobaRoomActor 投递读取房间/队内聊天历史请求。
     */
    suspend fun callMobaRoomChatHistory(mobaRoomChatHistoryAsk: MobaRoomChatHistoryAsk): MobaRoomChatHistoryAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomChatHistoryAsk.roomId), mobaRoomChatHistoryAsk)
            ?: MobaRoomChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(mobaRoomChatHistoryAsk.channel).build())
                .build()
    }

    /*
     功能：向 MobaRoomActor 投递发送房间/队内聊天请求。
     */
    suspend fun callMobaRoomChatSend(mobaRoomChatSendAsk: MobaRoomChatSendAsk): MobaRoomChatSendAnswer {
        return actorManagerService.callProto(MobaRoomActorId(mobaRoomChatSendAsk.roomId), mobaRoomChatSendAsk)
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
        mobaRoomActor: MobaRoomActor,
        mobaRoomCreateAsk: MobaRoomCreateAsk,
    ): MobaRoomCreateAnswer {
        // 1. 校验席位总数恰好为 10 并按座位号排序构建席位状态列表
        if (mobaRoomCreateAsk.seatsCount != 10) {
            return MobaRoomCreateAnswer.newBuilder()
                .setOk(false)
                .setMessage("英雄峡谷房间必须包含 10 个席位，当前=${mobaRoomCreateAsk.seatsCount}")
                .build()
        }
        val seats = mobaRoomCreateAsk.seatsList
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

        // 2. 生成确定性局内随机种子、绑定房间状态并启动 25 秒盲选阶段
        val matchSeed = Random.nextInt(1, Int.MAX_VALUE)
        val state = MobaRoomActorState(
            roomId = mobaRoomCreateAsk.roomId,
            replayId = mobaRoomCreateAsk.replayId,
            modeType = mobaRoomCreateAsk.modeType,
            aiDifficulty = mobaRoomCreateAsk.aiDifficulty,
            matchSeed = matchSeed,
            seats = seats,
            createdAtMs = GameClock.nowMillis(),
        )
        mobaRoomActor.state = state
        mobaRoomPhaseManager.enterHeroSelect(mobaRoomActor, state)
        return MobaRoomCreateAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理盲选英雄请求。
     */
    fun handleMobaRoomPickHero(
        mobaRoomActor: MobaRoomActor,
        mobaRoomPickHeroAsk: MobaRoomPickHeroAsk,
    ): MobaRoomPickHeroAnswer {
        val mobaPickHeroResp = mobaRoomPhaseManager.handlePickHero(mobaRoomActor, mobaRoomActor.state, mobaRoomPickHeroAsk.playerId, mobaRoomPickHeroAsk.request)
        return MobaRoomPickHeroAnswer.newBuilder().setResponse(mobaPickHeroResp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理加载进度上报。
     */
    fun handleMobaRoomLoadProgress(
        mobaRoomActor: MobaRoomActor,
        mobaRoomLoadProgressAsk: MobaRoomLoadProgressAsk,
    ): MobaRoomLoadProgressAnswer {
        val mobaLoadProgressResp = mobaRoomPhaseManager.handleLoadProgress(mobaRoomActor, mobaRoomActor.state, mobaRoomLoadProgressAsk.playerId, mobaRoomLoadProgressAsk.request)
        return MobaRoomLoadProgressAnswer.newBuilder().setResponse(mobaLoadProgressResp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理选人或加载阶段超时。
     */
    fun handleMobaRoomPhaseTimeout(
        mobaRoomActor: MobaRoomActor,
        phaseSeq: Int,
    ) {
        if (!mobaRoomActor.hasState()) {
            return
        }
        mobaRoomPhaseManager.handlePhaseTimeout(mobaRoomActor, mobaRoomActor.state, phaseSeq)
    }

    /*
     功能：在 MobaRoomActor 邮箱内接收帧同步操作指令。
     */
    fun handleMobaRoomFrameInput(
        mobaRoomActor: MobaRoomActor,
        mobaRoomFrameInputAsk: MobaRoomFrameInputAsk,
    ): MobaRoomFrameInputAnswer {
        val mobaFrameInputResp = mobaLockstepTickManager.handleSubmitFrameInput(mobaRoomActor.state, mobaRoomFrameInputAsk.playerId, mobaRoomFrameInputAsk.request)
        return MobaRoomFrameInputAnswer.newBuilder().setResponse(mobaFrameInputResp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内执行 20Hz 单拍逻辑封帧与聚包广播。
     */
    suspend fun handleMobaRoomLockstepTick(
        mobaRoomActor: MobaRoomActor,
        tickSeq: Long,
    ) {
        mobaLockstepTickManager.handleTick(mobaRoomActor, tickSeq)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理状态哈希上报。
     */
    fun handleMobaRoomStateHash(
        mobaRoomActor: MobaRoomActor,
        mobaRoomStateHashAsk: MobaRoomStateHashAsk,
    ): MobaRoomStateHashAnswer {
        val mobaStateHashResp = mobaConsensusManager.handleStateHash(mobaRoomActor.state, mobaRoomStateHashAsk.playerId, mobaRoomStateHashAsk.request)
        return MobaRoomStateHashAnswer.newBuilder().setResponse(mobaStateHashResp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理历史稀疏帧分页拉取。
     */
    fun handleMobaRoomSyncFrames(
        mobaRoomActor: MobaRoomActor,
        mobaRoomSyncFramesAsk: MobaRoomSyncFramesAsk,
    ): MobaRoomSyncFramesAnswer {
        val mobaSyncFramesResp = mobaReconnectManager.handleSyncFrames(mobaRoomActor.state, mobaRoomSyncFramesAsk.playerId, mobaRoomSyncFramesAsk.request)
        return MobaRoomSyncFramesAnswer.newBuilder().setResponse(mobaSyncFramesResp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理投降或认输请求。
     */
    suspend fun handleMobaRoomSurrender(
        mobaRoomActor: MobaRoomActor,
        mobaRoomSurrenderAsk: MobaRoomSurrenderAsk,
    ): MobaRoomSurrenderAnswer {
        val mobaSurrenderResp = mobaConsensusManager.handleSurrender(mobaRoomActor, mobaRoomActor.state, mobaRoomSurrenderAsk.playerId, mobaRoomSurrenderAsk.request)
        return MobaRoomSurrenderAnswer.newBuilder().setResponse(mobaSurrenderResp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理客户端终局结果上报。
     */
    suspend fun handleMobaRoomReportResult(
        mobaRoomActor: MobaRoomActor,
        mobaRoomReportResultAsk: MobaRoomReportResultAsk,
    ): MobaRoomReportResultAnswer {
        val mobaReportResultResp = mobaConsensusManager.handleReportResult(mobaRoomActor, mobaRoomActor.state, mobaRoomReportResultAsk.playerId, mobaRoomReportResultAsk.request)
        return MobaRoomReportResultAnswer.newBuilder().setResponse(mobaReportResultResp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理多端终局投票汇总窗口到期。
     */
    suspend fun handleMobaRoomResultWindowTimeout(
        mobaRoomActor: MobaRoomActor,
    ) {
        if (!mobaRoomActor.hasState()) {
            return
        }
        mobaConsensusManager.handleResultWindowTimeout(mobaRoomActor, mobaRoomActor.state)
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理玩家断线重连。
     */
    fun handleMobaRoomPlayerReconnect(
        mobaRoomActor: MobaRoomActor,
        mobaRoomPlayerReconnectAsk: MobaRoomPlayerReconnectAsk,
    ): MobaRoomPlayerReconnectAnswer {
        // 1. 委托重连管理器更新节点路由并补发对应阶段快照
        val reconnected = mobaReconnectManager.handlePlayerReconnect(
            mobaRoomActor.state,
            mobaRoomPlayerReconnectAsk.playerId,
            NodeId(mobaRoomPlayerReconnectAsk.newGameNodeId),
            mobaRoomPlayerReconnectAsk.latestBrief,
        )
        // 2. 封装重连结果错误码返回
        return MobaRoomPlayerReconnectAnswer.newBuilder()
            .setOk(reconnected)
            .setCode(if (reconnected) ErrorCode.ErrOk else ErrorCode.MobaRoomNotFound)
            .build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理玩家断线离线通知。
     */
    fun handleMobaRoomPlayerOffline(
        mobaRoomActor: MobaRoomActor,
        mobaRoomPlayerOfflineAsk: MobaRoomPlayerOfflineAsk,
    ): MobaRoomPlayerOfflineAnswer {
        val handled = mobaReconnectManager.handlePlayerOffline(mobaRoomActor.state, mobaRoomPlayerOfflineAsk.playerId)
        return MobaRoomPlayerOfflineAnswer.newBuilder().setOk(handled).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内读取房间或队内聊天历史。
     */
    fun handleMobaRoomChatHistory(
        mobaRoomActor: MobaRoomActor,
        mobaRoomChatHistoryAsk: MobaRoomChatHistoryAsk,
    ): MobaRoomChatHistoryAnswer {
        val chatHistoryResp = mobaRoomBroadcastManager.handleChatHistory(mobaRoomActor.state, mobaRoomChatHistoryAsk.playerId, mobaRoomChatHistoryAsk.channel)
        return MobaRoomChatHistoryAnswer.newBuilder().setResponse(chatHistoryResp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内发送房间或队内聊天。
     */
    fun handleMobaRoomChatSend(
        mobaRoomActor: MobaRoomActor,
        mobaRoomChatSendAsk: MobaRoomChatSendAsk,
    ): MobaRoomChatSendAnswer {
        val chatSendResp = mobaRoomBroadcastManager.handleChatSend(mobaRoomActor.state, mobaRoomChatSendAsk.playerId, mobaRoomChatSendAsk.request)
        return MobaRoomChatSendAnswer.newBuilder().setResponse(chatSendResp).build()
    }

    /*
     功能：在 MobaRoomActor 邮箱内处理 Room 停服关闭。
     */
    suspend fun handleMobaRoomShutdown(
        mobaRoomActor: MobaRoomActor,
        reason: String,
    ) {
        if (!mobaRoomActor.hasState()) {
            mobaRoomActor.close()
            return
        }
        mobaReplayArchiveManager.handleRoomShutdown(mobaRoomActor, mobaRoomActor.state, reason)
    }
}
