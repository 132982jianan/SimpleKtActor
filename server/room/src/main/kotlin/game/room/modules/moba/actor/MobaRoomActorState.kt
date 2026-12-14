package game.room.modules.moba.actor
import game.room.modules.moba.model.MobaClientResultReport
import game.room.modules.moba.model.MobaRecordedFrame
import game.room.modules.moba.model.MobaRoomPhase
import game.room.modules.moba.model.MobaSeatState
import game.room.modules.moba.model.MobaSurrenderVoteState
import game.common.actor.ActorStateBase
import game.common.modules.moba.config.MobaConfigModule
import game.proto.ChatMessage
import game.proto.MobaAiDifficulty
import game.proto.MobaFrameCmd
import game.proto.MobaMatchInitInfo
import game.proto.MobaModeType
import kotlinx.coroutines.Job

/**
 * 5v5 英雄峡谷纯内存房间状态（单 MobaRoomActor 串行拥有，无锁访问）。
 */
class MobaRoomActorState(
    val roomId: Long,
    val replayId: Long,
    val modeType: MobaModeType,
    val aiDifficulty: MobaAiDifficulty,
    val matchSeed: Int,
    val seats: MutableList<MobaSeatState>,
    val createdAtMs: Long,
) : ActorStateBase<MobaRoomActorId> {
    var phase: MobaRoomPhase = MobaRoomPhase.HERO_SELECT
    var phaseSeq: Int = 0
    var phaseDeadlineMs: Long = 0L
    var battleStartPhysicalMs: Long = 0L

    var currentFrame: Int = -1
    var tickSeq: Long = 0L

    // 待封帧指令缓冲（每 50ms 打包并清空）
    val pendingCmdList: MutableList<MobaFrameCmd> = ArrayList()
    // 本帧单玩家指令限流计数
    val playerId2FrameCmdCountMap: MutableMap<Long, Int> = HashMap()

    // 稀疏历史非空帧列表（按 frameIndex 升序）
    val sparseRecordedFrameList: MutableList<MobaRecordedFrame> = ArrayList()

    // 状态哈希监测：frameIndex -> (playerId -> hash)
    val frameIndex2PlayerHashMap: LinkedHashMap<Int, MutableMap<Long, Int>> = LinkedHashMap()
    val warnedDesyncFrameSet: MutableSet<Int> = HashSet()

    // 蓝方(1) / 红方(2) 投降投票态
    val teamId2SurrenderStateMap: MutableMap<Int, MobaSurrenderVoteState> = linkedMapOf(
        1 to MobaSurrenderVoteState(team = 1),
        2 to MobaSurrenderVoteState(team = 2),
    )

    // 多端终局上报收集池：playerId -> 报告
    val playerId2ResultReportMap: MutableMap<Long, MobaClientResultReport> = LinkedHashMap()
    var resultWindowStartedAtMs: Long = 0L

    // 异步终局结算参数（由 MobaRoomActor 脱离同步 RPC 回复路径后在独立邮箱消息中执行，防止与 PlayerActor 互等死锁）
    var pendingFinalizeWinnerTeam: Int = 0
    var pendingFinalizeEndReason: game.proto.MobaEndReason = game.proto.MobaEndReason.MobaEndUnknown
    var pendingFinalizeStatsList: List<game.proto.MobaPlayerBattleStats> = emptyList()

    // 全员真人断线开始物理时间戳（0 表示至少有一名真人在线）
    var allHumansOfflineSinceMs: Long = 0L

    // 双频道聊天缓存：全员 + 蓝队 + 红队
    val roomChatList: ArrayDeque<ChatMessage> = ArrayDeque()
    val blueTeamChatList: ArrayDeque<ChatMessage> = ArrayDeque()
    val redTeamChatList: ArrayDeque<ChatMessage> = ArrayDeque()

    // 定时协程任务句柄
    var phaseTimerJob: Job? = null
    var tickJob: Job? = null
    var resultWindowJob: Job? = null

    val closed: Boolean
        get() = phase == MobaRoomPhase.CLOSED

    fun findSeatByPlayerId(playerId: Long): MobaSeatState? {
        if (playerId <= 0L) {
            return null
        }
        return seats.firstOrNull { !it.isBot && it.playerId == playerId }
    }

    fun humanSeats(): List<MobaSeatState> {
        return seats.filter { !it.isBot && it.playerId > 0L }
    }

    fun onlineHumanSeats(): List<MobaSeatState> {
        return seats.filter { !it.isBot && it.playerId > 0L && it.online }
    }

    fun buildMatchInitProto(): MobaMatchInitInfo {
        return MobaMatchInitInfo.newBuilder()
            .setRoomId(roomId)
            .setReplayId(replayId)
            .setModeType(modeType)
            .setAiDifficulty(aiDifficulty)
            .setMatchSeed(matchSeed)
            .setTickMs(50)
            .setConfigVersion(MobaConfigModule.CONFIG_VERSION)
            .addAllSeats(seats.sortedBy { it.seat }.map { it.toSeatInitProto() })
            .build()
    }

    fun teamChatDeque(team: Int): ArrayDeque<ChatMessage> {
        return if (team == 1) {
            blueTeamChatList
        } else {
            redTeamChatList
        }
    }

    fun cancelAllTimers() {
        phaseTimerJob?.cancel()
        phaseTimerJob = null
        tickJob?.cancel()
        tickJob = null
        resultWindowJob?.cancel()
        resultWindowJob = null
    }
}
