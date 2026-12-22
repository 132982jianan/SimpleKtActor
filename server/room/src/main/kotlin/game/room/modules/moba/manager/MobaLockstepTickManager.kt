package game.room.modules.moba.manager

import game.room.modules.moba.actor.MobaRoomActor
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.modules.moba.config.MobaConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.proto.MobaCmdType
import game.proto.MobaFrameCmd
import game.proto.MobaFrameData
import game.proto.MobaFrameInputReq
import game.proto.MobaFrameInputResp
import game.proto.MobaFramePush
import game.proto.MobaPlayerStatusPush
import game.room.modules.moba.model.MobaRecordedFrame
import game.room.modules.moba.actor.MobaRoomActorId
import game.room.modules.moba.actor.MobaRoomActorState
import game.room.modules.moba.model.MobaRoomPhase
import game.rpc.proto.MobaLockstepTickAsk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 功能：英雄峡谷 20Hz（50ms）防积压帧同步时钟、指令收集与 seat 强校验、稀疏帧归档及断线 5s AI 托管注入管理器。
 */
object MobaLockstepTickManager : IService {
    const val TICK_INTERVAL_MS = 50L
    const val MAX_CMDS_PER_PLAYER_PER_FRAME = 6

    private val tickScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val mobaRoomBroadcastManager: MobaRoomBroadcastManager
        get() = SingletonFactory.getInst(MobaRoomBroadcastManager::class.java)

    private val mobaConsensusManager: MobaConsensusManager
        get() = SingletonFactory.getInst(MobaConsensusManager::class.java)

    private val mobaReplayArchiveManager: MobaReplayArchiveManager
        get() = SingletonFactory.getInst(MobaReplayArchiveManager::class.java)

    /*
     功能：校验并接收玩家提交的帧同步操作指令，强制覆写 seat 防止冒充并限制单帧指令频次。
     */
    fun handleSubmitFrameInput(
        state: MobaRoomActorState,
        playerId: Long,
        mobaFrameInputReq: MobaFrameInputReq,
    ): MobaFrameInputResp {
        // 1. 校验对局运行状态、玩家席位归属与单帧提交指令频次上限
        if (state.phase != MobaRoomPhase.RUNNING) {
            return MobaFrameInputResp.newBuilder().setCode(ErrorCode.MobaInvalidPhase).build()
        }
        val seatState = state.findSeatByPlayerId(playerId)
            ?: return MobaFrameInputResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build()

        val incomingList = mobaFrameInputReq.cmdsList
        if (incomingList.isEmpty()) {
            return MobaFrameInputResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        }

        val currentCount = state.playerId2FrameCmdCountMap[playerId] ?: 0
        if (currentCount + incomingList.size > MAX_CMDS_PER_PLAYER_PER_FRAME) {
            return MobaFrameInputResp.newBuilder().setCode(ErrorCode.MobaFrameInputTooFrequent).build()
        }

        // 2. 过滤服务端保留权威指令、强制覆写 seat 防冒充后写入本帧指令缓冲
        var accepted = 0
        for (rawCommand in incomingList) {
            // 禁止客户端伪造服务端权威指令
            if (
                rawCommand.cmdType == MobaCmdType.CmdUnknown ||
                rawCommand.cmdType == MobaCmdType.CmdAiTakeover ||
                rawCommand.cmdType == MobaCmdType.CmdTeamSurrender
            ) {
                continue
            }
            val sanitizedCommand = rawCommand.toBuilder()
                .setSeat(seatState.seat)
                .build()
            state.pendingCmdList.add(sanitizedCommand)
            accepted++
        }
        if (accepted > 0) {
            state.playerId2FrameCmdCountMap[playerId] = currentCount + accepted
        }
        return MobaFrameInputResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：由服务端权威向当前待封帧缓冲注入系统指令（如断线 5s AI 托管或投降通告）。
     */
    fun injectAuthorityCmd(state: MobaRoomActorState, authorityCommand: MobaFrameCmd) {
        if (state.phase == MobaRoomPhase.RUNNING || state.phase == MobaRoomPhase.SETTLING) {
            state.pendingCmdList.add(authorityCommand)
        }
    }

    /*
     功能：安排下一拍防积压 50ms 逻辑帧 Tick。
     */
    fun scheduleNextTick(
        mobaRoomActor: MobaRoomActor,
        delayMs: Long,
    ) {
        // 1. 校验房间处于运行或结算阶段并取消旧定时任务，递增防积压帧序号
        if (!mobaRoomActor.hasState()) {
            return
        }
        val state = mobaRoomActor.state
        if (state.closed || (state.phase != MobaRoomPhase.RUNNING && state.phase != MobaRoomPhase.SETTLING)) {
            return
        }
        state.tickJob?.cancel()
        val nextTickSeq = ++state.tickSeq
        val roomId = state.roomId
        val clampedDelay = delayMs.coerceIn(1L, TICK_INTERVAL_MS)
        // 2. 启动单次延迟协程，到期后向房间 Actor 投递下一拍锁步 Tick
        state.tickJob = tickScope.launch {
            delay(clampedDelay)
            actorManagerService.postProto(
                MobaRoomActorId(roomId),
                MobaLockstepTickAsk.newBuilder()
                    .setRoomId(roomId)
                    .setTickSeq(nextTickSeq)
                    .build(),
            )
        }
    }

    /*
     功能：在 MobaRoomActor 邮箱内执行单拍 50ms 封帧、断线托管注入、全员离线超时检测与聚包广播。
     */
    suspend fun handleTick(
        mobaRoomActor: MobaRoomActor,
        tickSeq: Long,
    ) {
        if (!mobaRoomActor.hasState()) {
            return
        }
        val state = mobaRoomActor.state
        if (state.closed || tickSeq != state.tickSeq) {
            return
        }
        if (state.phase != MobaRoomPhase.RUNNING && state.phase != MobaRoomPhase.SETTLING) {
            return
        }

        val startNanos = System.nanoTime()
        val nowPhysicalMs = System.currentTimeMillis()

        // 1. 检测全员真人离线超 60s 回收销毁
        if (state.onlineHumanSeats().isEmpty()) {
            if (state.allHumansOfflineSinceMs <= 0L) {
                state.allHumansOfflineSinceMs = nowPhysicalMs
            } else if (nowPhysicalMs - state.allHumansOfflineSinceMs >= MobaConfigModule.allOfflineDestroySec * 1000L) {
                mobaReplayArchiveManager.abortAllOffline(mobaRoomActor, state)
                return
            }
        } else {
            state.allHumansOfflineSinceMs = 0L
        }

        // 2. 检测单个玩家断线满 5s 自动注入确定性 AI 托管；或重连追平后解除托管
        val disconnectAiMs = MobaConfigModule.disconnectAiSec * 1000L
        for (seatState in state.seats) {
            if (seatState.isBot) {
                continue
            }
            if (!seatState.online && !seatState.aiTakeover && seatState.disconnectAtMs > 0L) {
                if (nowPhysicalMs - seatState.disconnectAtMs >= disconnectAiMs) {
                    seatState.aiTakeover = true
                    injectAuthorityCmd(
                        state,
                        MobaFrameCmd.newBuilder()
                            .setSeat(seatState.seat)
                            .setCmdType(MobaCmdType.CmdAiTakeover)
                            .setParam1(1)
                            .build(),
                    )
                    mobaRoomBroadcastManager.broadcastToAllHumans(
                        state,
                        MobaPlayerStatusPush.newBuilder()
                            .setRoomId(state.roomId)
                            .setSeat(seatState.seat)
                            .setPlayerId(seatState.playerId)
                            .setOnline(false)
                            .setAiTakeover(true)
                            .build(),
                    )
                }
            } else if (seatState.online && seatState.aiTakeover && seatState.pendingResumeFromAi) {
                seatState.aiTakeover = false
                seatState.pendingResumeFromAi = false
                injectAuthorityCmd(
                    state,
                    MobaFrameCmd.newBuilder()
                        .setSeat(seatState.seat)
                        .setCmdType(MobaCmdType.CmdAiTakeover)
                        .setParam1(0)
                        .build(),
                )
                mobaRoomBroadcastManager.broadcastToAllHumans(
                    state,
                    MobaPlayerStatusPush.newBuilder()
                        .setRoomId(state.roomId)
                        .setSeat(seatState.seat)
                        .setPlayerId(seatState.playerId)
                        .setOnline(true)
                        .setAiTakeover(false)
                        .build(),
                )
            }
        }

        // 3. 检测投降投票是否过期
        mobaConsensusManager.checkSurrenderTimeout(state, nowPhysicalMs)

        // 4. 推进帧号、按 seat 升序封帧并稀疏归档
        state.currentFrame += 1
        val frameIndex = state.currentFrame
        val frameCommands = if (state.pendingCmdList.isEmpty()) {
            emptyList()
        } else {
            val sortedCommands = state.pendingCmdList.sortedBy { it.seat }
            state.pendingCmdList.clear()
            state.playerId2FrameCmdCountMap.clear()
            sortedCommands
        }

        if (frameCommands.isNotEmpty()) {
            state.sparseRecordedFrameList.add(MobaRecordedFrame(frameIndex, frameCommands))
        }

        val framePush = MobaFramePush.newBuilder()
            .setRoomId(state.roomId)
            .setFrame(
                MobaFrameData.newBuilder()
                    .setFrameIndex(frameIndex)
                    .addAllCmds(frameCommands)
                    .build(),
            )
            .build()
        mobaRoomBroadcastManager.broadcastToAllHumans(state, framePush)

        // 5. 防僵局终极兜底（满 25min + 15s 仍未收到终局上报时强制收口）
        val hardMaxFrames = (MobaConfigModule.maxDurationSec + 15) * 20
        if (state.phase == MobaRoomPhase.RUNNING && frameIndex >= hardMaxFrames) {
            mobaConsensusManager.forceFallbackSettlement(mobaRoomActor, state)
            return
        }

        if (state.closed) {
            return
        }
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
        val nextDelayMs = (TICK_INTERVAL_MS - elapsedMs).coerceAtLeast(1L)
        scheduleNextTick(mobaRoomActor, nextDelayMs)
    }
}
