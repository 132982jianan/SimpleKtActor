package game.room.modules.fish.manager

import game.room.modules.fish.actor.FishSceneActor
import game.common.actor.Actor
import game.common.modules.fish.config.FishConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ErrorCode
import game.proto.FishRoomSnapshotPush
import game.proto.FishSeatChangeReason
import game.proto.FishSeatInfo
import game.proto.FishSeatUpdatePush
import game.proto.FishSitDownResp
import game.proto.FishSpectatorCountPush
import game.room.modules.fish.actor.FishSceneActorId
import game.room.modules.fish.actor.FishSceneActorState
import game.room.modules.fish.model.FishSeatState
import game.room.modules.fish.model.FishSpectatorState
import game.rpc.proto.CenterFishRoomClosedAsk
import game.rpc.proto.CenterSyncFishRoomStatsAsk
import game.rpc.proto.FishRoomAddSeatBulletsAnswer
import game.rpc.proto.FishRoomAddSeatBulletsAsk
import game.rpc.proto.FishRoomCreateAnswer
import game.rpc.proto.FishRoomCreateAsk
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
import game.rpc.proto.GameFishSeatLeaveSettleAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：捕鱼房间生命周期与座位/观战管理器（建房、进房观战、入座/换座/起立、退房、30s 断线保护、120s 挂机起立、60s 空房回收与快照构建）。
 */
object FishSceneLifecycleManager : IService {
    private val logger = KotlinLogging.logger {}

    private val fishSpawnerManager: FishSpawnerManager
        get() = SingletonFactory.getInst(FishSpawnerManager::class.java)

    private val fishSceneBroadcastManager: FishSceneBroadcastManager
        get() = SingletonFactory.getInst(FishSceneBroadcastManager::class.java)

    private val fishSceneTickManager: FishSceneTickManager
        get() = SingletonFactory.getInst(FishSceneTickManager::class.java)

    /*
     功能：创建纯内存捕鱼场景房间，初始化初始鱼群并启动 20Hz 防积压 Tick 循环。
     */
    fun handleCreate(
        actor: FishSceneActor,
        request: FishRoomCreateAsk,
    ): FishRoomCreateAnswer {
        // 1. 校验目标捕鱼场次是否已启用并构建场景状态
        val tierConfig = FishConfigModule.getEnabledTier(request.tierId)
            ?: return FishRoomCreateAnswer.newBuilder()
                .setOk(false)
                .setMessage("捕鱼场次不存在或未启用: tierId=${request.tierId}")
                .build()

        val state = FishSceneActorState(
            roomId = request.roomId,
            tierId = tierConfig.tierId,
            tierName = tierConfig.name,
            minCannonLevel = tierConfig.minCannonLevel,
            maxCannonLevel = tierConfig.maxCannonLevel,
            maxSeats = tierConfig.maxSeats,
            maxSpectators = tierConfig.maxSpectators,
        )
        // 2. 绑定 Actor 状态、生成初始鱼群并启动 20Hz 场景 Tick 调度
        actor.state = state
        fishSpawnerManager.initInitialFishes(state, tierConfig)
        fishSceneTickManager.scheduleNextTick(actor, 50L)

        logger.info { "创建捕鱼场景房间成功: roomId=${state.roomId}, tierId=${state.tierId}(${state.tierName})" }
        return FishRoomCreateAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：玩家以观战态加入捕鱼房间（若已在房内则刷新路由与快照），并广播最新观战人数。
     */
    fun handleJoin(
        state: FishSceneActorState,
        request: FishRoomJoinAsk,
    ): FishRoomJoinAnswer {
        // 1. 校验房间未关闭，若玩家已在座或已在观战表则直接刷新路由并下发快照
        if (state.closed) {
            return FishRoomJoinAnswer.newBuilder().setCode(ErrorCode.FishRoomNotFound).build()
        }
        val playerId = request.brief.playerId
        val gameNodeId = NodeId(request.gameNodeId)

        // 若已在座（如重复点击进房），刷新路由与快照即可
        val existingSeat = state.findSeatByPlayerId(playerId)
        if (existingSeat != null) {
            existingSeat.gameNodeId = gameNodeId
            existingSeat.brief = request.brief
            existingSeat.online = true
            existingSeat.disconnectExpireSceneTimeMs = 0L
            existingSeat.disconnectExpireLogicalMs = 0L
            existingSeat.lastActivitySceneTimeMs = state.sceneTimeMs
            state.emptySinceSceneTimeMs = -1L
            fishSceneBroadcastManager.pushToPlayer(gameNodeId, playerId, buildSnapshotForPlayer(state, playerId))
            return FishRoomJoinAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setTierId(state.tierId)
                .setSeatedCount(state.seatedCount())
                .setSpectatorCount(state.spectatorCount())
                .build()
        }

        // 若已在观战表，刷新路由与快照
        val existingSpectator = state.playerId2SpectatorMap[playerId]
        if (existingSpectator != null) {
            existingSpectator.gameNodeId = gameNodeId
            existingSpectator.brief = request.brief
            state.emptySinceSceneTimeMs = -1L
            fishSceneBroadcastManager.pushToPlayer(gameNodeId, playerId, buildSnapshotForPlayer(state, playerId))
            return FishRoomJoinAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setTierId(state.tierId)
                .setSeatedCount(state.seatedCount())
                .setSpectatorCount(state.spectatorCount())
                .build()
        }

        // 2. 校验观战席容量上限并登记新观战玩家
        if (state.spectatorCount() >= state.maxSpectators) {
            return FishRoomJoinAnswer.newBuilder()
                .setCode(ErrorCode.FishRoomFull)
                .setTierId(state.tierId)
                .setSeatedCount(state.seatedCount())
                .setSpectatorCount(state.spectatorCount())
                .build()
        }

        state.playerId2SpectatorMap[playerId] = FishSpectatorState(
            playerId = playerId,
            gameNodeId = gameNodeId,
            brief = request.brief,
            joinedAtSceneTimeMs = state.sceneTimeMs,
        )
        state.emptySinceSceneTimeMs = -1L

        // 3. 推送全量场景快照、广播最新观战人数并同步 Center 房间统计
        fishSceneBroadcastManager.pushToPlayer(gameNodeId, playerId, buildSnapshotForPlayer(state, playerId))
        broadcastSpectatorCount(state)
        syncCenterRoomStats(state, emptyList())

        return FishRoomJoinAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setTierId(state.tierId)
            .setSeatedCount(state.seatedCount())
            .setSpectatorCount(state.spectatorCount())
            .build()
    }

    /*
     功能：处理玩家入座指定空位、一键自动找空位或换座，确保带入子弹原子记账。
     */
    fun handleSitDown(
        state: FishSceneActorState,
        request: FishRoomSitDownAsk,
    ): FishRoomSitDownAnswer {
        // 1. 校验房间状态并解析目标座位号（-1 自动查找首个空座）
        if (state.closed) {
            return FishRoomSitDownAnswer.newBuilder()
                .setResponse(FishSitDownResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build())
                .setAcceptedBringIn(false)
                .build()
        }
        val playerId = request.playerId
        val gameNodeId = NodeId(request.gameNodeId)
        val existingSeat = state.findSeatByPlayerId(playerId)

        val resolvedSeat = if (request.targetSeat == -1) {
            state.findFirstEmptySeat()
        } else {
            request.targetSeat
        }
        if (request.targetSeat == -1 && resolvedSeat < 0) {
            return FishRoomSitDownAnswer.newBuilder()
                .setResponse(FishSitDownResp.newBuilder().setCode(ErrorCode.FishNoEmptySeat).build())
                .setAcceptedBringIn(false)
                .build()
        }
        if (resolvedSeat !in 0 until state.maxSeats) {
            return FishRoomSitDownAnswer.newBuilder()
                .setResponse(FishSitDownResp.newBuilder().setCode(ErrorCode.FishSeatInvalid).build())
                .setAcceptedBringIn(false)
                .build()
        }

        // 2. 若已在座则走换座分支：直接迁移座位状态与弹夹，不重复消耗带入子弹
        if (existingSeat != null) {
            if (existingSeat.seat == resolvedSeat) {
                return FishRoomSitDownAnswer.newBuilder()
                    .setResponse(
                        FishSitDownResp.newBuilder()
                            .setCode(ErrorCode.FishAlreadySeated)
                            .setSeat(existingSeat.seat)
                            .setBullets(existingSeat.escrowedBullets)
                            .setCannonLevel(existingSeat.cannonLevel)
                            .build(),
                    )
                    .setSwitchedSeat(false)
                    .setAcceptedBringIn(false)
                    .build()
            }
            if (state.seatIndex2SeatStateArray[resolvedSeat] != null) {
                return FishRoomSitDownAnswer.newBuilder()
                    .setResponse(FishSitDownResp.newBuilder().setCode(ErrorCode.FishSeatOccupied).build())
                    .setSwitchedSeat(false)
                    .setAcceptedBringIn(false)
                    .build()
            }

            // 换座：直接迁移已有座位对象，不消耗新的带入子弹
            val oldSeatIndex = existingSeat.seat
            state.seatIndex2SeatStateArray[oldSeatIndex] = null
            val movedSeat = existingSeat.copy(
                seat = resolvedSeat,
                gameNodeId = gameNodeId,
                brief = request.brief,
                aimAngle = FishPathMathManager.getDefaultSeatAngle(resolvedSeat),
                lastActivitySceneTimeMs = state.sceneTimeMs,
                online = true,
                disconnectExpireSceneTimeMs = 0L,
                disconnectExpireLogicalMs = 0L,
            )
            state.seatIndex2SeatStateArray[resolvedSeat] = movedSeat

            broadcastEmptySeat(state, oldSeatIndex, FishSeatChangeReason.FishSeatSwitchSeat, playerId)
            fishSceneBroadcastManager.broadcastToRoom(
                state,
                FishSeatUpdatePush.newBuilder()
                    .setRoomId(state.roomId)
                    .setSeat(movedSeat.toProto())
                    .setReason(FishSeatChangeReason.FishSeatSwitchSeat)
                    .setPreviousSeat(oldSeatIndex)
                    .setAffectedPlayerId(playerId)
                    .build(),
            )
            return FishRoomSitDownAnswer.newBuilder()
                .setResponse(
                    FishSitDownResp.newBuilder()
                        .setCode(ErrorCode.ErrOk)
                        .setSeat(resolvedSeat)
                        .setBullets(movedSeat.escrowedBullets)
                        .setCannonLevel(movedSeat.cannonLevel)
                        .build(),
                )
                .setSwitchedSeat(true)
                .setAcceptedBringIn(false)
                .build()
        }

        // 3. 从观战席正式入座：校验观战身份与目标空位，转移至座位表并接收托管带入子弹
        if (!state.playerId2SpectatorMap.containsKey(playerId)) {
            return FishRoomSitDownAnswer.newBuilder()
                .setResponse(FishSitDownResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build())
                .setAcceptedBringIn(false)
                .build()
        }
        if (state.seatIndex2SeatStateArray[resolvedSeat] != null) {
            return FishRoomSitDownAnswer.newBuilder()
                .setResponse(FishSitDownResp.newBuilder().setCode(ErrorCode.FishSeatOccupied).build())
                .setAcceptedBringIn(false)
                .build()
        }

        state.playerId2SpectatorMap.remove(playerId)
        val newSeat = FishSeatState(
            seat = resolvedSeat,
            playerId = playerId,
            gameNodeId = gameNodeId,
            brief = request.brief,
            cannonLevel = state.minCannonLevel,
            aimAngle = FishPathMathManager.getDefaultSeatAngle(resolvedSeat),
            escrowedBullets = request.bringInBullets.coerceAtLeast(0L),
            online = true,
            lastFireSceneTimeMs = 0L,
            lastActivitySceneTimeMs = state.sceneTimeMs,
        )
        state.seatIndex2SeatStateArray[resolvedSeat] = newSeat
        state.emptySinceSceneTimeMs = -1L

        // 4. 全房广播入座变更、更新观战人数并同步 Center 房间统计
        fishSceneBroadcastManager.broadcastToRoom(
            state,
            FishSeatUpdatePush.newBuilder()
                .setRoomId(state.roomId)
                .setSeat(newSeat.toProto())
                .setReason(FishSeatChangeReason.FishSeatSitDown)
                .setPreviousSeat(-1)
                .setAffectedPlayerId(playerId)
                .build(),
        )
        broadcastSpectatorCount(state)
        syncCenterRoomStats(state, emptyList())

        return FishRoomSitDownAnswer.newBuilder()
            .setResponse(
                FishSitDownResp.newBuilder()
                    .setCode(ErrorCode.ErrOk)
                    .setSeat(resolvedSeat)
                    .setBullets(newSeat.escrowedBullets)
                    .setCannonLevel(newSeat.cannonLevel)
                    .build(),
            )
            .setSwitchedSeat(false)
            .setAcceptedBringIn(true)
            .build()
    }

    /*
     功能：处理在座玩家主动离座转为观战，清空座位并返回剩余托管子弹与未上报收益交由 Game 同步入账。
     */
    fun handleStandUp(
        state: FishSceneActorState,
        request: FishRoomStandUpAsk,
    ): FishRoomStandUpAnswer {
        // 1. 校验玩家当前在座且观战席未满
        val seatState = state.findSeatByPlayerId(request.playerId)
            ?: return FishRoomStandUpAnswer.newBuilder()
                .setCode(ErrorCode.FishNotSeated)
                .build()

        if (state.spectatorCount() >= state.maxSpectators) {
            return FishRoomStandUpAnswer.newBuilder()
                .setCode(ErrorCode.FishRoomFull)
                .build()
        }

        // 2. 释放座位并转入观战席，广播空座与观战人数并同步 Center 统计
        state.seatIndex2SeatStateArray[seatState.seat] = null
        state.playerId2SpectatorMap[seatState.playerId] = FishSpectatorState(
            playerId = seatState.playerId,
            gameNodeId = seatState.gameNodeId,
            brief = seatState.brief,
            joinedAtSceneTimeMs = state.sceneTimeMs,
        )

        broadcastEmptySeat(state, seatState.seat, FishSeatChangeReason.FishSeatStandUp, seatState.playerId)
        broadcastSpectatorCount(state)
        syncCenterRoomStats(state, emptyList())

        // 3. 返回托管余弹、待入账收益与本场战绩统计供 Game 节点结清
        return FishRoomStandUpAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setReturnedBullets(seatState.escrowedBullets)
            .setPendingBeans(seatState.pendingBeans)
            .setPendingCaught(seatState.pendingCaught)
            .setPendingBossCaught(seatState.pendingBossCaught)
            .setPendingBulletsFired(seatState.pendingBulletsFired)
            .setPendingMaxSingleReward(seatState.pendingMaxSingleReward)
            .setSessionStats(seatState.toSessionStatsProto(state.tierId, state.tierName))
            .build()
    }

    /*
     功能：处理玩家主动离开捕鱼房间，若在座则一并移除座位并同步返回托管剩余子弹与未上报收益。
     */
    fun handleLeave(
        state: FishSceneActorState,
        request: FishRoomLeaveAsk,
    ): FishRoomLeaveAnswer {
        // 1. 若玩家在座则释放座位、广播空位、刷新空房计时并同步返回托管余弹与收益
        val playerId = request.playerId
        val seatState = state.findSeatByPlayerId(playerId)
        if (seatState != null) {
            state.seatIndex2SeatStateArray[seatState.seat] = null
            broadcastEmptySeat(state, seatState.seat, FishSeatChangeReason.FishSeatLeaveRoom, playerId)
            markEmptyIfNeeded(state)
            syncCenterRoomStats(state, listOf(playerId))
            return FishRoomLeaveAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setWasSeated(true)
                .setReturnedBullets(seatState.escrowedBullets)
                .setPendingBeans(seatState.pendingBeans)
                .setPendingCaught(seatState.pendingCaught)
                .setPendingBossCaught(seatState.pendingBossCaught)
                .setPendingBulletsFired(seatState.pendingBulletsFired)
                .setPendingMaxSingleReward(seatState.pendingMaxSingleReward)
                .setSessionStats(seatState.toSessionStatsProto(state.tierId, state.tierName))
                .build()
        }

        // 2. 若在观战席则移除观战记录并广播人数变化与同步 Center 路由
        val removedSpectator = state.playerId2SpectatorMap.remove(playerId)
        if (removedSpectator != null) {
            broadcastSpectatorCount(state)
            markEmptyIfNeeded(state)
            syncCenterRoomStats(state, listOf(playerId))
        }
        return FishRoomLeaveAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setWasSeated(false)
            .build()
    }

    /*
     功能：处理在座玩家房内购弹直充座位弹夹，成功时实时广播最新子弹与豆子数。
     */
    fun handleAddSeatBullets(
        state: FishSceneActorState,
        request: FishRoomAddSeatBulletsAsk,
    ): FishRoomAddSeatBulletsAnswer {
        // 1. 校验房间未关闭且目标玩家在座
        if (state.closed) {
            return FishRoomAddSeatBulletsAnswer.newBuilder().setOk(false).build()
        }
        val seatState = state.findSeatByPlayerId(request.playerId)
            ?: return FishRoomAddSeatBulletsAnswer.newBuilder().setOk(false).build()

        // 2. 直充座位托管子弹并刷新豆子显示与最近活跃时间
        seatState.escrowedBullets += request.addedBullets.coerceAtLeast(0L)
        if (request.latestBeans >= 0L) {
            seatState.brief = seatState.brief.toBuilder().setBeans(request.latestBeans).build()
        }
        seatState.lastActivitySceneTimeMs = state.sceneTimeMs

        // 3. 广播座位充值更新并返回当前总弹数
        fishSceneBroadcastManager.broadcastToRoom(
            state,
            FishSeatUpdatePush.newBuilder()
                .setRoomId(state.roomId)
                .setSeat(seatState.toProto())
                .setReason(FishSeatChangeReason.FishSeatBulletsRecharged)
                .setPreviousSeat(-1)
                .setAffectedPlayerId(request.playerId)
                .build(),
        )
        return FishRoomAddSeatBulletsAnswer.newBuilder()
            .setOk(true)
            .setTotalBullets(seatState.escrowedBullets)
            .build()
    }

    /*
     功能：处理玩家断线事件（观战玩家立即移出并通知 Center 清理路由；在座玩家进入 30 秒断线重连保护）。
     */
    fun handlePlayerOffline(
        state: FishSceneActorState,
        request: FishRoomPlayerOfflineAsk,
    ): FishRoomPlayerOfflineAnswer {
        // 1. 若为观战玩家断线则立即移出房间并通知 Center 注销路由
        val playerId = request.playerId
        val spectator = state.playerId2SpectatorMap.remove(playerId)
        if (spectator != null) {
            broadcastSpectatorCount(state)
            markEmptyIfNeeded(state)
            syncCenterRoomStats(state, listOf(playerId))
            return FishRoomPlayerOfflineAnswer.newBuilder()
                .setOk(true)
                .setRemoved(true)
                .build()
        }

        // 2. 若为在座玩家断线则标记离线、开启 30 秒宽限保留并全房广播断线状态
        val seatState = state.findSeatByPlayerId(playerId)
        if (seatState != null) {
            val graceMs = FishConfigModule.disconnectGraceSec * 1000L
            seatState.online = false
            seatState.disconnectExpireSceneTimeMs = state.sceneTimeMs + graceMs
            seatState.disconnectExpireLogicalMs = GameClock.nowMillis() + graceMs
            fishSceneBroadcastManager.broadcastToRoom(
                state,
                FishSeatUpdatePush.newBuilder()
                    .setRoomId(state.roomId)
                    .setSeat(seatState.toProto())
                    .setReason(FishSeatChangeReason.FishSeatDisconnect)
                    .setPreviousSeat(-1)
                    .setAffectedPlayerId(playerId)
                    .build(),
            )
            return FishRoomPlayerOfflineAnswer.newBuilder()
                .setOk(true)
                .setRemoved(false)
                .build()
        }

        return FishRoomPlayerOfflineAnswer.newBuilder()
            .setOk(false)
            .setRemoved(true)
            .build()
    }

    /*
     功能：处理玩家 30 秒断线宽限期内重连上线，刷新 Game 节点路由、恢复在线状态并下发全量快照。
     */
    fun handlePlayerReconnect(
        state: FishSceneActorState,
        request: FishRoomPlayerReconnectAsk,
    ): FishRoomPlayerReconnectAnswer {
        // 1. 校验房间未关闭并准备重连路由信息
        if (state.closed) {
            return FishRoomPlayerReconnectAnswer.newBuilder()
                .setOk(false)
                .setCode(ErrorCode.FishRoomNotFound)
                .build()
        }
        val playerId = request.playerId
        val newGameNodeId = NodeId(request.newGameNodeId)

        // 2. 若在座重连：恢复在线状态、清零断线计时、广播重连并补发全量快照
        val seatState = state.findSeatByPlayerId(playerId)
        if (seatState != null) {
            seatState.gameNodeId = newGameNodeId
            seatState.brief = request.latestBrief
            seatState.online = true
            seatState.disconnectExpireSceneTimeMs = 0L
            seatState.disconnectExpireLogicalMs = 0L
            seatState.lastActivitySceneTimeMs = state.sceneTimeMs

            fishSceneBroadcastManager.broadcastToRoom(
                state,
                FishSeatUpdatePush.newBuilder()
                    .setRoomId(state.roomId)
                    .setSeat(seatState.toProto())
                    .setReason(FishSeatChangeReason.FishSeatReconnect)
                    .setPreviousSeat(-1)
                    .setAffectedPlayerId(playerId)
                    .build(),
            )
            fishSceneBroadcastManager.pushToPlayer(newGameNodeId, playerId, buildSnapshotForPlayer(state, playerId))
            return FishRoomPlayerReconnectAnswer.newBuilder()
                .setOk(true)
                .setCode(ErrorCode.ErrOk)
                .setSeat(seatState.seat)
                .setSeatBullets(seatState.escrowedBullets)
                .build()
        }

        // 3. 若在观战席重连：刷新路由与快照，否则返回房间不存在
        val spectator = state.playerId2SpectatorMap[playerId]
        if (spectator != null) {
            spectator.gameNodeId = newGameNodeId
            spectator.brief = request.latestBrief
            fishSceneBroadcastManager.pushToPlayer(newGameNodeId, playerId, buildSnapshotForPlayer(state, playerId))
            return FishRoomPlayerReconnectAnswer.newBuilder()
                .setOk(true)
                .setCode(ErrorCode.ErrOk)
                .setSeat(-1)
                .setSeatBullets(0L)
                .build()
        }

        return FishRoomPlayerReconnectAnswer.newBuilder()
            .setOk(false)
            .setCode(ErrorCode.FishRoomNotFound)
            .build()
    }

    /*
     功能：每拍巡检在座玩家的 30 秒断线超时、120 秒未开火挂机起立以及 60 秒空房自动回收。
     */
    fun checkTimeoutsAndRecycle(
        actor: FishSceneActor,
        state: FishSceneActorState,
    ): Boolean {
        // 1. 遍历所有在座玩家，分别处理 30 秒断线超时退房与 120 秒挂机起立结算
        val afkTimeoutMs = FishConfigModule.afkStandUpSec * 1000L
        val nowLogicalMs = GameClock.nowMillis()
        val removedPlayerIds = mutableListOf<Long>()
        var spectatorChanged = false

        for (seatIndex in state.seatIndex2SeatStateArray.indices) {
            val seatState = state.seatIndex2SeatStateArray[seatIndex] ?: continue
            if (!seatState.online) {
                if (seatState.disconnectExpireSceneTimeMs > 0L &&
                    state.sceneTimeMs >= seatState.disconnectExpireSceneTimeMs
                ) {
                    // 30 秒断线超时：自动离座退房并离线回写剩余托管子弹与未入账收益
                    state.seatIndex2SeatStateArray[seatIndex] = null
                    removedPlayerIds.add(seatState.playerId)
                    broadcastEmptySeat(state, seatIndex, FishSeatChangeReason.FishSeatDisconnectTimeout, seatState.playerId)
                    postSeatLeaveSettleToGame(
                        state = state,
                        seatState = seatState,
                        reason = FishSeatChangeReason.FishSeatDisconnectTimeout,
                        leftRoom = true,
                        nowLogicalMs = nowLogicalMs,
                    )
                }
            } else if (state.sceneTimeMs - seatState.lastActivitySceneTimeMs >= afkTimeoutMs) {
                // 120 秒未开火/操作挂机：起立转为观战（若观战席已满则顺延退房），结清剩余托管子弹
                state.seatIndex2SeatStateArray[seatIndex] = null
                val canMoveToSpectator = state.spectatorCount() < state.maxSpectators
                if (canMoveToSpectator) {
                    state.playerId2SpectatorMap[seatState.playerId] = FishSpectatorState(
                        playerId = seatState.playerId,
                        gameNodeId = seatState.gameNodeId,
                        brief = seatState.brief,
                        joinedAtSceneTimeMs = state.sceneTimeMs,
                    )
                    spectatorChanged = true
                } else {
                    removedPlayerIds.add(seatState.playerId)
                }
                broadcastEmptySeat(state, seatIndex, FishSeatChangeReason.FishSeatAfkKick, seatState.playerId)
                postSeatLeaveSettleToGame(
                    state = state,
                    seatState = seatState,
                    reason = FishSeatChangeReason.FishSeatAfkKick,
                    leftRoom = !canMoveToSpectator,
                    nowLogicalMs = nowLogicalMs,
                )
            }
        }

        // 2. 广播观战人数变更并同步最新人数统计与离房清单至 Center
        if (spectatorChanged) {
            broadcastSpectatorCount(state)
        }
        if (removedPlayerIds.isNotEmpty() || spectatorChanged) {
            markEmptyIfNeeded(state)
            syncCenterRoomStats(state, removedPlayerIds)
        }

        // 3. 检测空房持续时长，达到回收阈值时自动关闭并回收房间
        if (state.totalPlayerCount() == 0) {
            if (state.emptySinceSceneTimeMs < 0L) {
                state.emptySinceSceneTimeMs = state.sceneTimeMs
            } else if (state.sceneTimeMs - state.emptySinceSceneTimeMs >= FishConfigModule.emptyRoomRecycleSec * 1000L) {
                closeAndRecycleRoom(actor, state)
                return true
            }
        } else {
            state.emptySinceSceneTimeMs = -1L
        }
        return false
    }

    /*
     功能：Room 节点优雅停服时停止 Tick，安全结清全部在座玩家的托管剩余子弹与收益并注销 Center 路由。
     */
    suspend fun handleShutdown(actor: FishSceneActor) {
        // 1. 幂等标记场景关闭并取消 20Hz Tick 任务
        if (!actor.hasState()) {
            actor.close()
            return
        }
        val state = actor.state
        if (state.closed) {
            actor.close()
            return
        }
        state.closed = true
        state.cancelTickJob()

        // 2. 逐位同步结清所有在座玩家的托管子弹与待入账收益，并清空观战席
        val nowLogicalMs = GameClock.nowMillis()
        val allPlayerIds = mutableListOf<Long>()
        for (seatIndex in state.seatIndex2SeatStateArray.indices) {
            val seatState = state.seatIndex2SeatStateArray[seatIndex] ?: continue
            state.seatIndex2SeatStateArray[seatIndex] = null
            allPlayerIds.add(seatState.playerId)
            val ask = buildSeatLeaveSettleAsk(
                state = state,
                seatState = seatState,
                reason = FishSeatChangeReason.FishSeatServerShutdown,
                leftRoom = true,
                nowLogicalMs = nowLogicalMs,
            )
            Cluster.callGame(seatState.gameNodeId) { stub ->
                stub.notifyFishSeatLeaveSettle(ask)
            }
        }
        for (spectatorId in state.playerId2SpectatorMap.keys) {
            allPlayerIds.add(spectatorId)
        }
        state.playerId2SpectatorMap.clear()

        // 3. 通知 Center 注销捕鱼房间及全员路由并关闭 Actor
        Cluster.callCenter { stub ->
            stub.fishRoomClosed(
                CenterFishRoomClosedAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .addAllPlayerIds(allPlayerIds)
                    .build(),
            )
        }
        actor.close()
        logger.info { "优雅停服已安全结清捕鱼房间: roomId=${state.roomId}, players=$allPlayerIds" }
    }

    /*
     功能：构建面向指定玩家的全量捕鱼场景对齐快照（含双时钟、冰冻态、4 座位、存活鱼、在飞子弹与近期聊天）。
     */
    fun buildSnapshotForPlayer(state: FishSceneActorState, playerId: Long): FishRoomSnapshotPush {
        // 1. 填充房间配置、双场景时钟、冰冻/鱼潮状态与本人座位号
        val mySeat = state.findSeatByPlayerId(playerId)?.seat ?: -1
        val builder = FishRoomSnapshotPush.newBuilder()
            .setRoomId(state.roomId)
            .setTierId(state.tierId)
            .setTierName(state.tierName)
            .setMinCannonLevel(state.minCannonLevel)
            .setMaxCannonLevel(state.maxCannonLevel)
            .setSceneTimeMs(state.sceneTimeMs)
            .setMotionTimeMs(state.motionTimeMs)
            .setFreezeUntilSceneTimeMs(state.freezeUntilSceneTimeMs)
            .setTidePhase(state.tidePhase)
            .setTideStyle(state.tideStyle)
            .setMySeat(mySeat)
            .setSpectatorCount(state.spectatorCount())
            .setMaxSpectators(state.maxSpectators)

        // 2. 按顺序装配全部 4 个座位（含空位默认朝向）、存活鱼、在飞子弹与近期聊天
        for (seatIndex in 0 until state.maxSeats) {
            val seatState = state.seatIndex2SeatStateArray[seatIndex]
            if (seatState != null) {
                builder.addSeats(seatState.toProto())
            } else {
                builder.addSeats(
                    FishSeatInfo.newBuilder()
                        .setSeat(seatIndex)
                        .setPlayerId(0L)
                        .setAimAngle(FishPathMathManager.getDefaultSeatAngle(seatIndex))
                        .build(),
                )
            }
        }
        for (fish in state.fishId2FishEntityMap.values) {
            if (fish.hp > 0) {
                builder.addFishes(fish.toProto())
            }
        }
        for (bullet in state.bulletId2FishBulletMap.values) {
            builder.addBullets(bullet.toProto())
        }
        builder.addAllRecentChats(state.recentChatList)
        return builder.build()
    }

    private fun closeAndRecycleRoom(
        actor: FishSceneActor,
        state: FishSceneActorState,
    ) {
        // 1. 标记场景关闭并停止 20Hz Tick 任务
        state.closed = true
        state.cancelTickJob()
        // 2. 通知 Center 移除空房索引并关闭场景 Actor
        Cluster.postCenter { stub ->
            stub.fishRoomClosed(
                CenterFishRoomClosedAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .build(),
            )
        }
        actor.close()
        logger.info { "空房超时自动回收捕鱼场景: roomId=${state.roomId}, tierId=${state.tierId}" }
    }

    private fun markEmptyIfNeeded(state: FishSceneActorState) {
        if (state.totalPlayerCount() == 0 && state.emptySinceSceneTimeMs < 0L) {
            state.emptySinceSceneTimeMs = state.sceneTimeMs
        }
    }

    private fun broadcastEmptySeat(
        state: FishSceneActorState,
        seatIndex: Int,
        reason: FishSeatChangeReason,
        affectedPlayerId: Long,
    ) {
        // 1. 组装空位重置后的座位更新消息并向全房广播
        fishSceneBroadcastManager.broadcastToRoom(
            state,
            FishSeatUpdatePush.newBuilder()
                .setRoomId(state.roomId)
                .setSeat(
                    FishSeatInfo.newBuilder()
                        .setSeat(seatIndex)
                        .setPlayerId(0L)
                        .setAimAngle(FishPathMathManager.getDefaultSeatAngle(seatIndex))
                        .build(),
                )
                .setReason(reason)
                .setPreviousSeat(-1)
                .setAffectedPlayerId(affectedPlayerId)
                .build(),
        )
    }

    private fun broadcastSpectatorCount(state: FishSceneActorState) {
        fishSceneBroadcastManager.broadcastToRoom(
            state,
            FishSpectatorCountPush.newBuilder()
                .setRoomId(state.roomId)
                .setSpectatorCount(state.spectatorCount())
                .setMaxSpectators(state.maxSpectators)
                .build(),
        )
    }

    private fun syncCenterRoomStats(state: FishSceneActorState, removedPlayerIds: List<Long>) {
        Cluster.postCenter { stub ->
            stub.syncFishRoomStats(
                CenterSyncFishRoomStatsAsk.newBuilder()
                    .setRoomId(state.roomId)
                    .setSeatedCount(state.seatedCount())
                    .setSpectatorCount(state.spectatorCount())
                    .addAllRemovedPlayerIds(removedPlayerIds)
                    .build(),
            )
        }
    }

    private fun postSeatLeaveSettleToGame(
        state: FishSceneActorState,
        seatState: FishSeatState,
        reason: FishSeatChangeReason,
        leftRoom: Boolean,
        nowLogicalMs: Long,
    ) {
        val ask = buildSeatLeaveSettleAsk(state, seatState, reason, leftRoom, nowLogicalMs)
        Cluster.postGame(seatState.gameNodeId) { stub ->
            stub.notifyFishSeatLeaveSettle(ask)
        }
    }

    private fun buildSeatLeaveSettleAsk(
        state: FishSceneActorState,
        seatState: FishSeatState,
        reason: FishSeatChangeReason,
        leftRoom: Boolean,
        nowLogicalMs: Long,
    ): GameFishSeatLeaveSettleAsk {
        // 1. 封装玩家离座时的托管余弹、待入账收益与本场累计战绩为 RPC 结算请求
        return GameFishSeatLeaveSettleAsk.newBuilder()
            .setPlayerId(seatState.playerId)
            .setRoomId(state.roomId)
            .setTierId(state.tierId)
            .setTierName(state.tierName)
            .setReason(reason)
            .setLeftRoom(leftRoom)
            .setReturnedBullets(seatState.escrowedBullets)
            .setPendingBeans(seatState.pendingBeans)
            .setPendingCaught(seatState.pendingCaught)
            .setPendingBossCaught(seatState.pendingBossCaught)
            .setPendingBulletsFired(seatState.pendingBulletsFired)
            .setPendingMaxSingleReward(seatState.pendingMaxSingleReward)
            .setSessionBulletsFired(seatState.sessionBulletsFired)
            .setSessionFishCaught(seatState.sessionFishCaught)
            .setSessionBossCaught(seatState.sessionBossCaught)
            .setSessionBeansEarned(seatState.sessionBeansEarned)
            .setHappenedAtMillis(nowLogicalMs)
            .build()
    }
}
