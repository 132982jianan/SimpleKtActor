package game.room.modules.moba.manager

import game.room.modules.moba.actor.MobaRoomActor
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
import game.room.modules.moba.actor.MobaRoomActorId
import game.room.modules.moba.actor.MobaRoomActorState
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
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
    ) {
        val selectSec = MobaConfigModule.heroSelectSec
        state.phase = MobaRoomPhase.HERO_SELECT
        state.phaseDeadlineMs = GameClock.nowMillis() + selectSec * 1000L

        // AI 机器人先按五路自动补齐推荐英雄（同队不重复）
        assignBotHeroesForTeam(state, team = 1)
        assignBotHeroesForTeam(state, team = 2)

        pushHeroSelectSnapshotToAll(state)
        schedulePhaseTimeout(mobaRoomActor, state, selectSec * 1000L)
    }

    /*
     功能：处理盲选阶段玩家选英雄、切换召唤师技能或确认锁定请求。
     */
    fun handlePickHero(
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
        playerId: Long,
        mobaPickHeroReq: MobaPickHeroReq,
    ): MobaPickHeroResp {
        // 1. 校验盲选阶段、玩家归属与未锁定状态
        if (state.phase != MobaRoomPhase.HERO_SELECT) {
            return MobaPickHeroResp.newBuilder().setCode(ErrorCode.MobaInvalidPhase).build()
        }
        val seatState = state.findSeatByPlayerId(playerId)
            ?: return MobaPickHeroResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build()
        if (seatState.locked) {
            return MobaPickHeroResp.newBuilder().setCode(ErrorCode.MobaHeroAlreadyLocked).build()
        }

        // 2. 校验目标英雄合法性与同队去重（若与同队 AI 撞车则自动替 AI 换英雄）
        val targetHeroId = if (mobaPickHeroReq.heroId > 0) mobaPickHeroReq.heroId else seatState.heroId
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

        // 3. 更新召唤师技能与锁定状态，推送本队盲选快照并在全员锁定时转入加载阶段
        if (mobaPickHeroReq.summonerD in 1..2) {
            seatState.summonerD = mobaPickHeroReq.summonerD
        }
        if (mobaPickHeroReq.summonerF in 1..2) {
            seatState.summonerF = mobaPickHeroReq.summonerF
        }
        if (seatState.summonerD == seatState.summonerF) {
            seatState.summonerF = if (seatState.summonerD == 1) 2 else 1
        }

        if (mobaPickHeroReq.lockIn) {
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
            enterLoading(mobaRoomActor, state)
        }
        return MobaPickHeroResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：自动补齐未选英雄的席位并进入最长 15 秒的 3D 场景加载同步屏障。
     */
    fun enterLoading(
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
    ) {
        // 1. 校验当前处于盲选阶段并取消盲选超时定时任务
        if (state.phase != MobaRoomPhase.HERO_SELECT) {
            return
        }
        state.phaseTimerJob?.cancel()
        state.phaseTimerJob = null

        // 2. 为两队未选英雄席位自动补齐同队不重复英雄并标记 AI 就绪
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

        // 3. 切换至 LOADING 阶段、推送全员加载快照并启动加载超时屏障计时
        val loadSec = MobaConfigModule.loadTimeoutSec
        state.phase = MobaRoomPhase.LOADING
        state.phaseDeadlineMs = GameClock.nowMillis() + loadSec * 1000L

        pushLoadingSnapshotToAll(state)
        schedulePhaseTimeout(mobaRoomActor, state, loadSec * 1000L)
    }

    /*
     功能：处理客户端 3D 场景加载进度上报；全员就绪后即刻从第 0 帧开战。
     */
    fun handleLoadProgress(
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
        playerId: Long,
        mobaLoadProgressReq: MobaLoadProgressReq,
    ): MobaLoadProgressResp {
        // 1. 校验加载阶段与玩家归属，单调更新其加载百分比与就绪标记
        if (state.phase != MobaRoomPhase.LOADING) {
            return MobaLoadProgressResp.newBuilder().setCode(ErrorCode.MobaInvalidPhase).build()
        }
        val seatState = state.findSeatByPlayerId(playerId)
            ?: return MobaLoadProgressResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build()

        val clampedProgress = mobaLoadProgressReq.progress.coerceIn(0, 100)
        if (clampedProgress > seatState.loadProgress) {
            seatState.loadProgress = clampedProgress
        }
        if (mobaLoadProgressReq.ready || seatState.loadProgress >= 100) {
            seatState.loadProgress = 100
            seatState.ready = true
        }

        // 2. 广播全员加载进度，在线真人全部就绪时立即触发开战
        pushLoadingSnapshotToAll(state)

        val onlineHumans = state.onlineHumanSeats()
        if (onlineHumans.isNotEmpty() && onlineHumans.all { it.ready }) {
            startBattle(mobaRoomActor, state)
        }
        return MobaLoadProgressResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理盲选阶段或加载屏障阶段超时，自动推进至下一阶段。
     */
    fun handlePhaseTimeout(
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
        phaseSeq: Int,
    ) {
        // 1. 校验房间未关闭且 phaseSeq 匹配，过滤过期阶段超时事件
        if (state.closed || phaseSeq != state.phaseSeq) {
            return
        }
        // 2. 按当前阶段自动推进至加载屏障或正式开战
        when (state.phase) {
            MobaRoomPhase.HERO_SELECT -> {
                enterLoading(mobaRoomActor, state)
            }
            MobaRoomPhase.LOADING -> {
                startBattle(mobaRoomActor, state)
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
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
    ) {
        // 1. 校验处于 LOADING 阶段，取消加载计时器并切入 RUNNING 帧同步阶段
        if (state.phase != MobaRoomPhase.LOADING) {
            return
        }
        state.phaseTimerJob?.cancel()
        state.phaseTimerJob = null

        state.phase = MobaRoomPhase.RUNNING
        state.battleStartPhysicalMs = System.currentTimeMillis()
        state.currentFrame = -1

        // 2. 全房广播开战初始化包并启动 20Hz 确定性帧同步 Tick
        val battleStartPush = MobaBattleStartPush.newBuilder()
            .setMatchInit(state.buildMatchInitProto())
            .build()
        mobaRoomBroadcastManager.broadcastToAllHumans(state, battleStartPush)
        mobaLockstepTickManager.scheduleNextTick(mobaRoomActor, MobaLockstepTickManager.TICK_INTERVAL_MS)
        logger.info {
            "英雄峡谷正式开战(Frame=0): roomId=${state.roomId}, replayId=${state.replayId}, mode=${state.modeType}, seed=${state.matchSeed}"
        }
    }

    /*
     功能：向指定玩家单独下发其所在队伍的盲选状态快照（断线重连时调用）。
     */
    fun pushHeroSelectSnapshotToPlayer(state: MobaRoomActorState, seatState: MobaSeatState) {
        // 1. 计算盲选剩余秒数并筛选本队所有席位状态
        val remainSec = ((state.phaseDeadlineMs - GameClock.nowMillis()) / 1000L).toInt().coerceAtLeast(0)
        val allies = state.seats.filter { it.team == seatState.team }.sortedBy { it.seat }.map { it.toSelectProto() }
        // 2. 组装盲选快照并私发给指定玩家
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
        // 1. 计算加载倒计时并收集全部 10 席位加载进度
        val remainSec = ((state.phaseDeadlineMs - GameClock.nowMillis()) / 1000L).toInt().coerceAtLeast(0)
        val allSeats = state.seats.sortedBy { it.seat }.map { it.toLoadProto() }
        // 2. 组装加载进度快照并私发给指定玩家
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
        // 1. 计算盲选倒计时并提取该阵营全部席位选择状态
        val remainSec = ((state.phaseDeadlineMs - GameClock.nowMillis()) / 1000L).toInt().coerceAtLeast(0)
        val allies = state.seats.filter { it.team == team }.sortedBy { it.seat }.map { it.toSelectProto() }
        // 2. 逐位向该阵营在线真人推送带本人座位视角的盲选快照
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
        // 1. 计算加载倒计时并收集全部 10 席位加载进度
        val remainSec = ((state.phaseDeadlineMs - GameClock.nowMillis()) / 1000L).toInt().coerceAtLeast(0)
        val allSeats = state.seats.sortedBy { it.seat }.map { it.toLoadProto() }
        // 2. 逐位向全部在线真人推送带本人座位视角的加载快照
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
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
        delayMs: Long,
    ) {
        // 1. 取消旧阶段计时器并递增防竞态 phaseSeq
        state.phaseTimerJob?.cancel()
        val nextPhaseSeq = ++state.phaseSeq
        val roomId = state.roomId
        // 2. 启动定时协程在到期后向房间 Actor 投递阶段超时事件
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
