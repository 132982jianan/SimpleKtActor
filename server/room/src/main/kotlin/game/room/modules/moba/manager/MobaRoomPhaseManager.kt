package game.room.modules.moba.manager

import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.modules.moba.config.MobaConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ErrorCode
import game.proto.MobaBattleStartPush
import game.proto.MobaHeroSelectPush
import game.proto.MobaLoadProgressReq
import game.proto.MobaLoadProgressResp
import game.proto.MobaLoadingPush
import game.proto.MobaPickHeroReq
import game.proto.MobaPickHeroResp
import game.room.modules.moba.model.MobaRoomActorId
import game.room.modules.moba.model.MobaRoomActorState
import game.room.modules.moba.model.MobaRoomPhase
import game.room.modules.moba.model.MobaSeatState
import game.rpc.proto.MobaPhaseTimeoutAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 功能：英雄峡谷 25s 盲选英雄、AI 五路自动补位、15s 加载同步屏障与阶段流转调度管理器。
 */
object MobaRoomPhaseManager : IService {
    private val phaseScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)
    private val logger = KotlinLogging.logger {}

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val mobaRoomBroadcastManager: MobaRoomBroadcastManager
        get() = SingletonFactory.getInst(MobaRoomBroadcastManager::class.java)

    private val mobaLockstepTickManager: MobaLockstepTickManager
        get() = SingletonFactory.getInst(MobaLockstepTickManager::class.java)

    /*
     功能：启动 25 秒盲选阶段，自动为两队 AI 席位按五路互补预选英雄并向两队推送各自盲选快照。
     */
    fun enterHeroSelect(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        state: MobaRoomActorState,
    ) {
        val selectSec = MobaConfigModule.heroSelectSec
        state.phase = MobaRoomPhase.HERO_SELECT
        state.phaseDeadlineMs = GameClock.nowMillis() + selectSec * 1000L

        // AI 机器人先按五路自动补齐推荐英雄（同队不重复）
        assignBotHeroesForTeam(state, team = 1)
        assignBotHeroesForTeam(state, team = 2)

        pushHeroSelectSnapshotToAll(state)
        schedulePhaseTimeout(actor, state, selectSec * 1000L)
    }

    /*
     功能：处理盲选阶段玩家选英雄、切换召唤师技能或确认锁定请求。
     */
    fun handlePickHero(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        state: MobaRoomActorState,
        playerId: Long,
        request: MobaPickHeroReq,
    ): MobaPickHeroResp {
        if (state.phase != MobaRoomPhase.HERO_SELECT) {
            return MobaPickHeroResp.newBuilder().setCode(ErrorCode.MobaInvalidPhase).build()
        }
        val seatState = state.findSeatByPlayerId(playerId)
            ?: return MobaPickHeroResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build()
        if (seatState.locked) {
            return MobaPickHeroResp.newBuilder().setCode(ErrorCode.MobaHeroAlreadyLocked).build()
        }

        val targetHeroId = if (request.heroId > 0) request.heroId else seatState.heroId
        if (targetHeroId > 0) {
            if (!MobaConfigModule.isValidHero(targetHeroId)) {
                return MobaPickHeroResp.newBuilder().setCode(ErrorCode.MobaHeroNotFound).build()
            }
            // 同队真人之间不允许重复选择同一英雄；若被本队 AI 占了则自动给该 AI 换同队未用英雄
            val conflictHuman = state.seats.firstOrNull {
                it.team == seatState.team && it.seat != seatState.seat && !it.isBot && it.heroId == targetHeroId
            }
            if (conflictHuman != null) {
                return MobaPickHeroResp.newBuilder().setCode(ErrorCode.MobaHeroAlreadyPicked).build()
            }
            val conflictBot = state.seats.firstOrNull {
                it.team == seatState.team && it.seat != seatState.seat && it.isBot && it.heroId == targetHeroId
            }
            if (conflictBot != null) {
                val usedHeroSet = state.seats
                    .filter { it.team == seatState.team && it.seat != conflictBot.seat && it.heroId > 0 }
                    .mapTo(HashSet()) { it.heroId }
                usedHeroSet.add(targetHeroId)
                conflictBot.heroId = MobaConfigModule.pickFallbackHeroForRole(conflictBot.roleSlot, usedHeroSet)
            }
            seatState.heroId = targetHeroId
        }

        if (request.summonerD in 1..2) {
            seatState.summonerD = request.summonerD
        }
        if (request.summonerF in 1..2) {
            seatState.summonerF = request.summonerF
        }
        if (seatState.summonerD == seatState.summonerF) {
            seatState.summonerF = if (seatState.summonerD == 1) 2 else 1
        }

        if (request.lockIn) {
            if (seatState.heroId <= 0) {
                val usedHeroSet = state.seats
                    .filter { it.team == seatState.team && it.heroId > 0 }
                    .mapTo(HashSet()) { it.heroId }
                seatState.heroId = MobaConfigModule.pickFallbackHeroForRole(seatState.roleSlot, usedHeroSet)
            }
            seatState.locked = true
        }

        pushHeroSelectSnapshotToTeam(state, seatState.team)

        // 全员真人均已锁定，立即进入 3D 场景加载阶段
        val allHumansLocked = state.humanSeats().all { it.locked }
        if (allHumansLocked) {
            enterLoading(actor, state)
        }
        return MobaPickHeroResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：自动补齐未选英雄的席位并进入最长 15 秒的 3D 场景加载同步屏障。
     */
    fun enterLoading(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        state: MobaRoomActorState,
    ) {
        if (state.phase != MobaRoomPhase.HERO_SELECT) {
            return
        }
        state.phaseTimerJob?.cancel()
        state.phaseTimerJob = null

        // 为未选或未锁定的席位补全同队不重复英雄
        for (team in 1..2) {
            val usedHeroSet = state.seats
                .filter { it.team == team && it.heroId > 0 }
                .mapTo(HashSet()) { it.heroId }
            for (seatState in state.seats) {
                if (seatState.team != team) {
                    continue
                }
                if (seatState.heroId <= 0) {
                    val pickedHeroId = MobaConfigModule.pickFallbackHeroForRole(seatState.roleSlot, usedHeroSet)
                    seatState.heroId = pickedHeroId
                    usedHeroSet.add(pickedHeroId)
                }
                seatState.locked = true
                if (seatState.isBot) {
                    seatState.loadProgress = 100
                    seatState.ready = true
                }
            }
        }

        val loadSec = MobaConfigModule.loadTimeoutSec
        state.phase = MobaRoomPhase.LOADING
        state.phaseDeadlineMs = GameClock.nowMillis() + loadSec * 1000L

        pushLoadingSnapshotToAll(state)
        schedulePhaseTimeout(actor, state, loadSec * 1000L)
    }

    /*
     功能：处理客户端 3D 场景加载进度上报；全员就绪后即刻从第 0 帧开战。
     */
    fun handleLoadProgress(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        state: MobaRoomActorState,
        playerId: Long,
        request: MobaLoadProgressReq,
    ): MobaLoadProgressResp {
        if (state.phase != MobaRoomPhase.LOADING) {
            return MobaLoadProgressResp.newBuilder().setCode(ErrorCode.MobaInvalidPhase).build()
        }
        val seatState = state.findSeatByPlayerId(playerId)
            ?: return MobaLoadProgressResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build()

        val clampedProgress = request.progress.coerceIn(0, 100)
        if (clampedProgress > seatState.loadProgress) {
            seatState.loadProgress = clampedProgress
        }
        if (request.ready || seatState.loadProgress >= 100) {
            seatState.loadProgress = 100
            seatState.ready = true
        }

        pushLoadingSnapshotToAll(state)

        val onlineHumans = state.onlineHumanSeats()
        if (onlineHumans.isNotEmpty() && onlineHumans.all { it.ready }) {
            startBattle(actor, state)
        }
        return MobaLoadProgressResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理盲选阶段或加载屏障阶段超时，自动推进至下一阶段。
     */
    fun handlePhaseTimeout(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        state: MobaRoomActorState,
        phaseSeq: Int,
    ) {
        if (state.closed || phaseSeq != state.phaseSeq) {
            return
        }
        when (state.phase) {
            MobaRoomPhase.HERO_SELECT -> {
                enterLoading(actor, state)
            }
            MobaRoomPhase.LOADING -> {
                startBattle(actor, state)
            }
            else -> {
                // 其余阶段忽略
            }
        }
    }

    /*
     功能：正式进入 20Hz 确定性帧同步运行阶段，下发 MobaBattleStartPush 并启动第 0 帧时钟。
     */
    fun startBattle(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        state: MobaRoomActorState,
    ) {
        if (state.phase != MobaRoomPhase.LOADING) {
            return
        }
        state.phaseTimerJob?.cancel()
        state.phaseTimerJob = null

        state.phase = MobaRoomPhase.RUNNING
        state.battleStartPhysicalMs = System.currentTimeMillis()
        state.currentFrame = -1

        val battleStartPush = MobaBattleStartPush.newBuilder()
            .setMatchInit(state.buildMatchInitProto())
            .build()
        mobaRoomBroadcastManager.broadcastToAllHumans(state, battleStartPush)
        mobaLockstepTickManager.scheduleNextTick(actor, MobaLockstepTickManager.TICK_INTERVAL_MS)
        logger.info {
            "英雄峡谷正式开战(Frame=0): roomId=${state.roomId}, replayId=${state.replayId}, mode=${state.modeType}, seed=${state.matchSeed}"
        }
    }

    /*
     功能：向指定玩家单独下发其所在队伍的盲选状态快照（断线重连时调用）。
     */
    fun pushHeroSelectSnapshotToPlayer(state: MobaRoomActorState, seatState: MobaSeatState) {
        val remainSec = ((state.phaseDeadlineMs - GameClock.nowMillis()) / 1000L).toInt().coerceAtLeast(0)
        val allies = state.seats.filter { it.team == seatState.team }.sortedBy { it.seat }.map { it.toSelectProto() }
        val push = MobaHeroSelectPush.newBuilder()
            .setRoomId(state.roomId)
            .setModeType(state.modeType)
            .setMySeat(seatState.seat)
            .setMyTeam(seatState.team)
            .setDeadlineMs(state.phaseDeadlineMs)
            .setRemainSec(remainSec)
            .addAllAllies(allies)
            .build()
        mobaRoomBroadcastManager.pushToPlayer(seatState.gameNodeId, seatState.playerId, push)
    }

    /*
     功能：向指定玩家单独下发 3D 场景加载进度快照（断线重连时调用）。
     */
    fun pushLoadingSnapshotToPlayer(state: MobaRoomActorState, seatState: MobaSeatState) {
        val remainSec = ((state.phaseDeadlineMs - GameClock.nowMillis()) / 1000L).toInt().coerceAtLeast(0)
        val allSeats = state.seats.sortedBy { it.seat }.map { it.toLoadProto() }
        val push = MobaLoadingPush.newBuilder()
            .setRoomId(state.roomId)
            .setModeType(state.modeType)
            .setMySeat(seatState.seat)
            .setMyTeam(seatState.team)
            .setDeadlineMs(state.phaseDeadlineMs)
            .setRemainSec(remainSec)
            .addAllSeats(allSeats)
            .build()
        mobaRoomBroadcastManager.pushToPlayer(seatState.gameNodeId, seatState.playerId, push)
    }

    private fun assignBotHeroesForTeam(state: MobaRoomActorState, team: Int) {
        val usedHeroSet = state.seats
            .filter { it.team == team && it.heroId > 0 }
            .mapTo(HashSet()) { it.heroId }
        for (seatState in state.seats) {
            if (seatState.team == team && seatState.isBot && seatState.heroId <= 0) {
                val pickedHeroId = MobaConfigModule.pickFallbackHeroForRole(seatState.roleSlot, usedHeroSet)
                seatState.heroId = pickedHeroId
                seatState.locked = true
                usedHeroSet.add(pickedHeroId)
            }
        }
    }

    private fun pushHeroSelectSnapshotToAll(state: MobaRoomActorState) {
        pushHeroSelectSnapshotToTeam(state, team = 1)
        pushHeroSelectSnapshotToTeam(state, team = 2)
    }

    private fun pushHeroSelectSnapshotToTeam(state: MobaRoomActorState, team: Int) {
        val remainSec = ((state.phaseDeadlineMs - GameClock.nowMillis()) / 1000L).toInt().coerceAtLeast(0)
        val allies = state.seats.filter { it.team == team }.sortedBy { it.seat }.map { it.toSelectProto() }
        for (seatState in state.seats) {
            if (!seatState.isBot && seatState.team == team && seatState.online) {
                val push = MobaHeroSelectPush.newBuilder()
                    .setRoomId(state.roomId)
                    .setModeType(state.modeType)
                    .setMySeat(seatState.seat)
                    .setMyTeam(seatState.team)
                    .setDeadlineMs(state.phaseDeadlineMs)
                    .setRemainSec(remainSec)
                    .addAllAllies(allies)
                    .build()
                mobaRoomBroadcastManager.pushToPlayer(seatState.gameNodeId, seatState.playerId, push)
            }
        }
    }

    private fun pushLoadingSnapshotToAll(state: MobaRoomActorState) {
        val remainSec = ((state.phaseDeadlineMs - GameClock.nowMillis()) / 1000L).toInt().coerceAtLeast(0)
        val allSeats = state.seats.sortedBy { it.seat }.map { it.toLoadProto() }
        for (seatState in state.seats) {
            if (!seatState.isBot && seatState.online) {
                val push = MobaLoadingPush.newBuilder()
                    .setRoomId(state.roomId)
                    .setModeType(state.modeType)
                    .setMySeat(seatState.seat)
                    .setMyTeam(seatState.team)
                    .setDeadlineMs(state.phaseDeadlineMs)
                    .setRemainSec(remainSec)
                    .addAllSeats(allSeats)
                    .build()
                mobaRoomBroadcastManager.pushToPlayer(seatState.gameNodeId, seatState.playerId, push)
            }
        }
    }

    private fun schedulePhaseTimeout(
        actor: Actor<MobaRoomActorId, MobaRoomActorState>,
        state: MobaRoomActorState,
        delayMs: Long,
    ) {
        state.phaseTimerJob?.cancel()
        val nextPhaseSeq = ++state.phaseSeq
        val roomId = state.roomId
        state.phaseTimerJob = phaseScope.launch {
            delay(delayMs.coerceAtLeast(500L))
            actorManagerService.postProto(
                MobaRoomActorId(roomId),
                MobaPhaseTimeoutAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPhaseSeq(nextPhaseSeq)
                    .build(),
            )
        }
    }
}
