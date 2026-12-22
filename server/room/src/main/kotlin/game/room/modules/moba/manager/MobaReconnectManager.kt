package game.room.modules.moba.manager

import game.common.nacos.NodeId
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.proto.MobaPlayerStatusPush
import game.proto.MobaReconnectInitPush
import game.proto.MobaSyncFramesReq
import game.proto.MobaSyncFramesResp
import game.proto.PlayerBrief
import game.room.modules.moba.actor.MobaRoomActorState
import game.room.modules.moba.model.MobaRoomPhase

/*
 功能：英雄峡谷玩家断线宽限、重连快照恢复与稀疏历史帧分页下发（高速追帧）管理器。
 */
object MobaReconnectManager : IService {
    private const val MAX_SYNC_BATCH_FRAMES = 2000

    private val mobaRoomBroadcastManager: MobaRoomBroadcastManager
        get() = SingletonFactory.getInst(MobaRoomBroadcastManager::class.java)

    private val mobaRoomPhaseManager: MobaRoomPhaseManager
        get() = SingletonFactory.getInst(MobaRoomPhaseManager::class.java)

    /*
     功能：标记玩家断线并启动 5s AI 托管倒计时（全员离线时开始 60s 回收计时）。
     */
    fun handlePlayerOffline(state: MobaRoomActorState, playerId: Long): Boolean {
        // 1. 校验房间状态并标记目标席位离线、记录断线时间戳（若全员离线则开始回收计时）
        if (state.closed) {
            return false
        }
        val seatState = state.findSeatByPlayerId(playerId) ?: return false
        seatState.online = false
        seatState.disconnectAtMs = System.currentTimeMillis()
        seatState.pendingResumeFromAi = false
        if (state.onlineHumanSeats().isEmpty() && state.allHumansOfflineSinceMs <= 0L) {
            state.allHumansOfflineSinceMs = System.currentTimeMillis()
        }

        // 2. 向其余在线真人广播该席位的离线与托管状态
        mobaRoomBroadcastManager.broadcastToAllHumans(
            state,
            MobaPlayerStatusPush.newBuilder()
                .setRoomId(state.roomId)
                .setSeat(seatState.seat)
                .setPlayerId(seatState.playerId)
                .setOnline(false)
                .setAiTakeover(seatState.aiTakeover)
                .build(),
        )
        return true
    }

    /*
     功能：玩家重连恢复英雄峡谷房间，更新 gameNodeId 并按当前房间阶段下发对应快照或追帧初始化包。
     */
    fun handlePlayerReconnect(
        state: MobaRoomActorState,
        playerId: Long,
        newGameNodeId: NodeId,
        latestBrief: PlayerBrief,
    ): Boolean {
        // 1. 校验房间未关闭并刷新重连席位的 Game 节点、在线状态与离线计时器
        if (state.closed) {
            return false
        }
        val seatState = state.findSeatByPlayerId(playerId) ?: return false
        seatState.gameNodeId = newGameNodeId
        seatState.brief = latestBrief
        seatState.online = true
        seatState.disconnectAtMs = 0L
        state.allHumansOfflineSinceMs = 0L

        // 2. 向房内在线真人广播该玩家已恢复在线
        mobaRoomBroadcastManager.broadcastToAllHumans(
            state,
            MobaPlayerStatusPush.newBuilder()
                .setRoomId(state.roomId)
                .setSeat(seatState.seat)
                .setPlayerId(seatState.playerId)
                .setOnline(true)
                .setAiTakeover(seatState.aiTakeover)
                .build(),
        )

        // 3. 按当前对局阶段（盲选/加载/战斗）下发对应快照或高速追帧初始化包
        when (state.phase) {
            MobaRoomPhase.HERO_SELECT -> {
                mobaRoomPhaseManager.pushHeroSelectSnapshotToPlayer(state, seatState)
            }
            MobaRoomPhase.LOADING -> {
                mobaRoomPhaseManager.pushLoadingSnapshotToPlayer(state, seatState)
            }
            MobaRoomPhase.RUNNING, MobaRoomPhase.SETTLING -> {
                val initPush = MobaReconnectInitPush.newBuilder()
                    .setMatchInit(state.buildMatchInitProto())
                    .setMySeat(seatState.seat)
                    .setMyTeam(seatState.team)
                    .setCurrentServerFrame(state.currentFrame.coerceAtLeast(0))
                    .addAllRoomChats(state.roomChatList)
                    .addAllTeamChats(state.teamChatDeque(seatState.team))
                    .build()
                mobaRoomBroadcastManager.pushToPlayer(newGameNodeId, playerId, initPush)
            }
            MobaRoomPhase.CLOSED -> {
                return false
            }
        }
        return true
    }

    /*
     功能：按帧号区间分页返回稀疏历史非空帧列表；玩家追平至服务端最新帧时安排下一拍解除 AI 托管。
     */
    fun handleSyncFrames(
        state: MobaRoomActorState,
        playerId: Long,
        mobaSyncFramesReq: MobaSyncFramesReq,
    ): MobaSyncFramesResp {
        // 1. 校验玩家归属与对局运行/结算阶段，计算本次分页覆盖帧区间
        val seatState = state.findSeatByPlayerId(playerId)
            ?: return MobaSyncFramesResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build()
        if (state.phase != MobaRoomPhase.RUNNING && state.phase != MobaRoomPhase.SETTLING) {
            return MobaSyncFramesResp.newBuilder().setCode(ErrorCode.MobaInvalidPhase).build()
        }

        val serverFrame = state.currentFrame.coerceAtLeast(0)
        val fromFrame = mobaSyncFramesReq.fromFrame.coerceAtLeast(0)
        val batchSpan = mobaSyncFramesReq.batchSize.coerceIn(100, MAX_SYNC_BATCH_FRAMES)
        val coveredToFrame = minOf(serverFrame, fromFrame + batchSpan - 1)
        val hasMore = coveredToFrame < serverFrame

        // 2. 筛选区间内的稀疏非空指令帧；追平至最新帧时标记下一拍解除 AI 托管
        val matchedFrames = state.sparseRecordedFrameList
            .filter { it.frameIndex in fromFrame..coveredToFrame }
            .map { it.toProto() }

        if (!hasMore && seatState.aiTakeover) {
            seatState.pendingResumeFromAi = true
        }

        return MobaSyncFramesResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setCurrentServerFrame(serverFrame)
            .setCoveredToFrame(coveredToFrame)
            .setHasMore(hasMore)
            .addAllFrames(matchedFrames)
            .build()
    }
}
