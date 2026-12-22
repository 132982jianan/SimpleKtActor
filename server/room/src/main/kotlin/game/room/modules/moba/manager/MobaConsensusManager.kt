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
import game.proto.MobaDesyncWarnPush
import game.proto.MobaEndReason
import game.proto.MobaFrameCmd
import game.proto.MobaModeType
import game.proto.MobaReportResultReq
import game.proto.MobaReportResultResp
import game.proto.MobaStateHashReq
import game.proto.MobaStateHashResp
import game.proto.MobaSurrenderPush
import game.proto.MobaSurrenderReq
import game.proto.MobaSurrenderResp
import game.room.modules.moba.model.MobaClientResultReport
import game.room.modules.moba.actor.MobaRoomActorId
import game.room.modules.moba.actor.MobaRoomActorState
import game.room.modules.moba.model.MobaRoomPhase
import game.room.modules.moba.model.MobaSurrenderVoteState
import game.rpc.proto.MobaResultWindowTimeoutAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 功能：英雄峡谷每 2s 状态哈希一致性抽检、多端多数票终局共识裁决、投降投票状态机与 25min 防僵局兜底管理器。
 */
object MobaConsensusManager : IService {
    private const val MAX_HASH_HISTORY_FRAMES = 100
    private const val SURRENDER_VOTE_DURATION_MS = 20_000L
    private const val SURRENDER_COOLDOWN_MS = 60_000L
    private const val RESULT_WINDOW_MS = 3_000L
    private const val MIN_BOT_VALID_FRAMES = 20

    private val consensusScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)
    private val logger = KotlinLogging.logger {}

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val mobaRoomBroadcastManager: MobaRoomBroadcastManager
        get() = SingletonFactory.getInst(MobaRoomBroadcastManager::class.java)

    private val mobaLockstepTickManager: MobaLockstepTickManager
        get() = SingletonFactory.getInst(MobaLockstepTickManager::class.java)

    private val mobaReplayArchiveManager: MobaReplayArchiveManager
        get() = SingletonFactory.getInst(MobaReplayArchiveManager::class.java)

    /*
     功能：记录客户端每 2s 上报的逻辑核 FNV-1a 哈希值；同一帧发现多端分歧时记录详细 WARN 日志并向少数端告警。
     */
    fun handleStateHash(
        state: MobaRoomActorState,
        playerId: Long,
        mobaStateHashReq: MobaStateHashReq,
    ): MobaStateHashResp {
        // 1. 校验玩家归属与对局阶段，登记本帧客户端上报的逻辑状态哈希并维护定长窗口
        val seatState = state.findSeatByPlayerId(playerId)
            ?: return MobaStateHashResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build()
        if (state.phase != MobaRoomPhase.RUNNING && state.phase != MobaRoomPhase.SETTLING) {
            return MobaStateHashResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        }

        val frameIndex = mobaStateHashReq.frameIndex
        val reportedHash = mobaStateHashReq.stateHash
        val player2HashMap = state.frameIndex2PlayerHashMap.computeIfAbsent(frameIndex) { LinkedHashMap() }
        player2HashMap[playerId] = reportedHash

        while (state.frameIndex2PlayerHashMap.size > MAX_HASH_HISTORY_FRAMES) {
            val oldestKey = state.frameIndex2PlayerHashMap.keys.firstOrNull() ?: break
            state.frameIndex2PlayerHashMap.remove(oldestKey)
            state.warnedDesyncFrameSet.remove(oldestKey)
        }

        // 2. 若同一帧出现不同哈希值，以多数派哈希为准记录分歧日志并向偏离端发送 Desync 告警
        val distinctHashes = player2HashMap.values.distinct()
        if (distinctHashes.size >= 2 && state.warnedDesyncFrameSet.add(frameIndex)) {
            val hash2CountMap = player2HashMap.values.groupingBy { it }.eachCount()
            val majorityHash = hash2CountMap.maxByOrNull { it.value }?.key ?: reportedHash
            logger.warn {
                "检测到英雄峡谷状态哈希分歧(Desync): roomId=${state.roomId}, frame=$frameIndex, majority=$majorityHash, reports=$player2HashMap"
            }
            for ((reportedPlayerId, hashValue) in player2HashMap) {
                if (hashValue != majorityHash) {
                    val targetSeat = state.findSeatByPlayerId(reportedPlayerId) ?: continue
                    if (targetSeat.online) {
                        mobaRoomBroadcastManager.pushToPlayer(
                            targetSeat.gameNodeId,
                            targetSeat.playerId,
                            MobaDesyncWarnPush.newBuilder()
                                .setRoomId(state.roomId)
                                .setFrameIndex(frameIndex)
                                .setExpectedHash(majorityHash)
                                .setReportedHash(hashValue)
                                .build(),
                        )
                    }
                }
            }
        }
        return MobaStateHashResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理投降发起、投降表决或快速人机主动认输。
     */
    suspend fun handleSurrender(
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
        playerId: Long,
        mobaSurrenderReq: MobaSurrenderReq,
    ): MobaSurrenderResp {
        // 1. 校验对局运行中状态与玩家归属；快速人机模式支持随时认输并直接安排终局结算
        if (state.phase != MobaRoomPhase.RUNNING) {
            return MobaSurrenderResp.newBuilder().setCode(ErrorCode.MobaInvalidPhase).build()
        }
        val seatState = state.findSeatByPlayerId(playerId)
            ?: return MobaSurrenderResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build()

        // 快速人机（1 真人）支持随时认输结算并保留回放
        if (state.modeType == MobaModeType.MobaModeBot) {
            if (!mobaSurrenderReq.agree) {
                return MobaSurrenderResp.newBuilder().setCode(ErrorCode.ErrOk).build()
            }
            val oppositeTeam = if (seatState.team == 1) 2 else 1
            mobaLockstepTickManager.injectAuthorityCmd(
                state,
                MobaFrameCmd.newBuilder()
                    .setSeat(seatState.seat)
                    .setCmdType(MobaCmdType.CmdTeamSurrender)
                    .setParam1(seatState.team)
                    .build(),
            )
            scheduleAsyncFinalize(
                state = state,
                winnerTeam = oppositeTeam,
                endReason = MobaEndReason.MobaEndSurrender,
                statsList = emptyList(),
            )
            return MobaSurrenderResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        }

        // 2. 多人模式校验最早投降时长与发起冷却，记录发起或表决票数
        // 好友约战与 5v5 真人匹配：需满 surrenderMinSec（默认 5 分钟）
        val elapsedSec = state.currentFrame.coerceAtLeast(0) / 20
        if (elapsedSec < MobaConfigModule.surrenderMinSec) {
            return MobaSurrenderResp.newBuilder().setCode(ErrorCode.MobaSurrenderTooEarly).build()
        }

        val nowPhysicalMs = System.currentTimeMillis()
        val voteState = state.teamId2SurrenderStateMap.getValue(seatState.team)
        val onlineTeamHumans = state.seats.filter { !it.isBot && it.team == seatState.team && it.online }
        val totalVoters = onlineTeamHumans.size.coerceAtLeast(1)
        val requiredAgree = if (totalVoters >= 5) {
            4
        } else {
            ceil(totalVoters * 0.75).toInt().coerceAtLeast(1)
        }

        if (!voteState.active) {
            if (!mobaSurrenderReq.agree) {
                return MobaSurrenderResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
            }
            if (nowPhysicalMs < voteState.cooldownUntilMs) {
                return MobaSurrenderResp.newBuilder().setCode(ErrorCode.MobaSurrenderInCooldown).build()
            }
            voteState.active = true
            voteState.initiatorPlayerId = playerId
            voteState.playerId2AgreeMap.clear()
            voteState.playerId2AgreeMap[playerId] = true
            voteState.expireAtMs = nowPhysicalMs + SURRENDER_VOTE_DURATION_MS
        } else {
            voteState.playerId2AgreeMap[playerId] = mobaSurrenderReq.agree
        }

        // 3. 统计赞成/反对票数并向本队广播进度，达标则注入投降指令并结算，否决则进入冷却
        val agreeCount = voteState.playerId2AgreeMap.values.count { it }
        val rejectCount = voteState.playerId2AgreeMap.values.count { !it }
        val passed = agreeCount >= requiredAgree
        val impossibleToPass = (totalVoters - rejectCount) < requiredAgree
        val finished = passed || impossibleToPass

        pushSurrenderState(state, voteState, agreeCount, rejectCount, requiredAgree, totalVoters, finished, passed)

        if (passed) {
            voteState.active = false
            val oppositeTeam = if (seatState.team == 1) 2 else 1
            mobaLockstepTickManager.injectAuthorityCmd(
                state,
                MobaFrameCmd.newBuilder()
                    .setSeat(seatState.seat)
                    .setCmdType(MobaCmdType.CmdTeamSurrender)
                    .setParam1(seatState.team)
                    .build(),
            )
            scheduleAsyncFinalize(
                state = state,
                winnerTeam = oppositeTeam,
                endReason = MobaEndReason.MobaEndSurrender,
                statsList = emptyList(),
            )
        } else if (impossibleToPass) {
            voteState.active = false
            voteState.cooldownUntilMs = nowPhysicalMs + SURRENDER_COOLDOWN_MS
        }

        return MobaSurrenderResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：每拍检测进行中的投降投票是否超时，超时未凑够票数自动判失败并进入 60s 冷却。
     */
    fun checkSurrenderTimeout(state: MobaRoomActorState, nowPhysicalMs: Long) {
        for (voteState in state.teamId2SurrenderStateMap.values) {
            if (voteState.active && nowPhysicalMs >= voteState.expireAtMs) {
                voteState.active = false
                voteState.cooldownUntilMs = nowPhysicalMs + SURRENDER_COOLDOWN_MS
                val agreeCount = voteState.playerId2AgreeMap.values.count { it }
                val rejectCount = voteState.playerId2AgreeMap.values.count { !it }
                val totalVoters = state.seats.count { !it.isBot && it.team == voteState.team && it.online }.coerceAtLeast(1)
                val requiredAgree = if (totalVoters >= 5) 4 else ceil(totalVoters * 0.75).toInt().coerceAtLeast(1)
                pushSurrenderState(state, voteState, agreeCount, rejectCount, requiredAgree, totalVoters, finished = true, passed = false)
            }
        }
    }

    /*
     功能：处理客户端终局上报（推毁水晶或满 25min 强判）；单真人模式直验结算，多真人模式采用 3s 多数票共识裁决。
     */
    suspend fun handleReportResult(
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
        playerId: Long,
        mobaReportResultReq: MobaReportResultReq,
    ): MobaReportResultResp {
        // 1. 校验对局阶段、玩家归属、胜方参数与防秒报最低帧数阈值
        if (state.phase != MobaRoomPhase.RUNNING && state.phase != MobaRoomPhase.SETTLING) {
            return MobaReportResultResp.newBuilder().setCode(ErrorCode.MobaInvalidPhase).build()
        }
        state.findSeatByPlayerId(playerId)
            ?: return MobaReportResultResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build()
        if (mobaReportResultReq.winnerTeam !in 1..2) {
            return MobaReportResultResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }

        // 防开局秒报胜利作弊校验
        val minValidFrames = if (mobaReportResultReq.endReason == MobaEndReason.MobaEndSurrender) 0 else MIN_BOT_VALID_FRAMES
        if (state.currentFrame < minValidFrames && mobaReportResultReq.endFrame < minValidFrames) {
            return MobaReportResultResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }

        // 2. 登记该客户端的终局上报记录，单真人或人机局直接安排异步终局结算
        val report = MobaClientResultReport(
            playerId = playerId,
            winnerTeam = mobaReportResultReq.winnerTeam,
            endFrame = mobaReportResultReq.endFrame.coerceAtLeast(state.currentFrame.coerceAtLeast(0)),
            endReason = if (mobaReportResultReq.endReason == MobaEndReason.MobaEndUnknown) {
                MobaEndReason.MobaEndNexusDestroyed
            } else {
                mobaReportResultReq.endReason
            },
            finalStateHash = mobaReportResultReq.finalStateHash,
            statsList = mobaReportResultReq.statsList,
            reportedAtMs = System.currentTimeMillis(),
        )
        state.playerId2ResultReportMap[playerId] = report

        val onlineHumanCount = state.onlineHumanSeats().size.coerceAtLeast(1)
        if (state.modeType == MobaModeType.MobaModeBot || onlineHumanCount <= 1) {
            scheduleAsyncFinalize(
                state = state,
                winnerTeam = report.winnerTeam,
                endReason = report.endReason,
                statsList = report.statsList,
            )
            return MobaReportResultResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        }

        // 3. 多真人模式开启 3s 结果汇总窗口，若达成多数票共识则立即安排结算
        if (state.phase == MobaRoomPhase.RUNNING) {
            state.phase = MobaRoomPhase.SETTLING
            state.resultWindowStartedAtMs = System.currentTimeMillis()
            scheduleResultWindowTimeout(state.roomId, state)
        }

        val consensusWinner = findMajorityConsensusReport(state, onlineHumanCount)
        if (consensusWinner != null) {
            scheduleAsyncFinalize(
                state = state,
                winnerTeam = consensusWinner.winnerTeam,
                endReason = consensusWinner.endReason,
                statsList = consensusWinner.statsList,
            )
        }
        return MobaReportResultResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理异步触发的终局结算或 3s 结果汇总窗超时裁决（在独立邮箱消息中执行，彻底规避与 PlayerActor 的重入死锁）。
     */
    suspend fun handleResultWindowTimeout(
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
    ) {
        // 1. 校验房间仍处于 SETTLING 阶段，若已锁定待结算胜方则直接归档结算
        if (state.closed || state.phase != MobaRoomPhase.SETTLING) {
            return
        }
        if (state.pendingFinalizeWinnerTeam in 1..2) {
            mobaReplayArchiveManager.finalizeAndArchive(
                mobaRoomActor = mobaRoomActor,
                state = state,
                winnerTeam = state.pendingFinalizeWinnerTeam,
                endReason = state.pendingFinalizeEndReason,
                statsList = state.pendingFinalizeStatsList,
            )
            return
        }
        // 2. 否则按窗口内最高票上报结果收口，无任何有效上报时走超时强判兜底
        val bestReport = pickHighestVoteReport(state)
        if (bestReport != null) {
            mobaReplayArchiveManager.finalizeAndArchive(
                mobaRoomActor = mobaRoomActor,
                state = state,
                winnerTeam = bestReport.winnerTeam,
                endReason = bestReport.endReason,
                statsList = bestReport.statsList,
            )
        } else {
            forceFallbackSettlement(mobaRoomActor, state)
        }
    }

    /*
     功能：满 25min+15s 仍无客户端终局上报时的兜底强判收口。
     */
    suspend fun forceFallbackSettlement(
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
    ) {
        // 1. 若房间已关闭则直接返回，否则优先采用最高票上报数据（无则默认蓝方胜）
        if (state.closed) {
            return
        }
        val bestReport = pickHighestVoteReport(state)
        val winnerTeam = bestReport?.winnerTeam ?: 1
        val statsList = bestReport?.statsList ?: emptyList()
        // 2. 以超时强判原因执行终局结算与回放归档
        mobaReplayArchiveManager.finalizeAndArchive(
            mobaRoomActor = mobaRoomActor,
            state = state,
            winnerTeam = winnerTeam,
            endReason = MobaEndReason.MobaEndTimeoutForce,
            statsList = statsList,
        )
    }

    private fun findMajorityConsensusReport(
        state: MobaRoomActorState,
        onlineHumanCount: Int,
    ): MobaClientResultReport? {
        val requiredMajority = onlineHumanCount / 2 + 1
        val grouped = state.playerId2ResultReportMap.values.groupBy { it.winnerTeam to it.finalStateHash }
        val winningGroup = grouped.values.firstOrNull { it.size >= requiredMajority } ?: return null
        return winningGroup.firstOrNull()
    }

    private fun pickHighestVoteReport(state: MobaRoomActorState): MobaClientResultReport? {
        if (state.playerId2ResultReportMap.isEmpty()) {
            return null
        }
        val grouped = state.playerId2ResultReportMap.values.groupBy { it.winnerTeam to it.finalStateHash }
        val bestGroup = grouped.values.maxByOrNull { it.size } ?: return null
        return bestGroup.firstOrNull()
    }

    private fun pushSurrenderState(
        state: MobaRoomActorState,
        voteState: MobaSurrenderVoteState,
        agreeCount: Int,
        rejectCount: Int,
        requiredAgree: Int,
        totalVoters: Int,
        finished: Boolean,
        passed: Boolean,
    ) {
        // 1. 构建投降投票当前进度推送消息
        val push = MobaSurrenderPush.newBuilder()
            .setRoomId(state.roomId)
            .setTeam(voteState.team)
            .setInitiatorPlayerId(voteState.initiatorPlayerId)
            .setAgreeCount(agreeCount)
            .setRejectCount(rejectCount)
            .setRequiredAgree(requiredAgree)
            .setTotalVoters(totalVoters)
            .setExpireAtMs(voteState.expireAtMs)
            .setFinished(finished)
            .setPassed(passed)
            .build()
        // 2. 仅向本阵营在线真人广播投降投票状态
        mobaRoomBroadcastManager.broadcastToTeam(state, voteState.team, push)
    }

    private fun scheduleAsyncFinalize(
        state: MobaRoomActorState,
        winnerTeam: Int,
        endReason: MobaEndReason,
        statsList: List<game.proto.MobaPlayerBattleStats>,
    ) {
        // 1. 切换至 SETTLING 并缓存待结算胜方、原因与战绩列表，取消旧汇总定时任务
        state.phase = MobaRoomPhase.SETTLING
        state.pendingFinalizeWinnerTeam = winnerTeam
        state.pendingFinalizeEndReason = endReason
        state.pendingFinalizeStatsList = statsList
        state.resultWindowJob?.cancel()
        // 2. 异步投递独立邮箱消息触发终局归档，规避与 PlayerActor 的同步调用环路
        val roomId = state.roomId
        state.resultWindowJob = consensusScope.launch {
            actorManagerService.postProto(
                MobaRoomActorId(roomId),
                MobaResultWindowTimeoutAsk.newBuilder().setRoomId(roomId).build(),
            )
        }
    }

    private fun scheduleResultWindowTimeout(roomId: Long, state: MobaRoomActorState) {
        state.resultWindowJob?.cancel()
        state.resultWindowJob = consensusScope.launch {
            delay(RESULT_WINDOW_MS)
            actorManagerService.postProto(
                MobaRoomActorId(roomId),
                MobaResultWindowTimeoutAsk.newBuilder().setRoomId(roomId).build(),
            )
        }
    }
}
