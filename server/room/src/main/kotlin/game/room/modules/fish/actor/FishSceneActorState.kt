package game.room.modules.fish.actor
import game.room.modules.fish.model.FishBulletState
import game.room.modules.fish.model.FishEntityState
import game.room.modules.fish.model.FishSeatState
import game.room.modules.fish.model.FishSpectatorState
import game.common.actor.ActorStateBase
import game.proto.ChatMessage
import kotlinx.coroutines.Job

/**
 * 单个纯内存捕鱼场景房间运行时状态（由 FishSceneActor 单协程串行访问）。
 */
class FishSceneActorState(
    val roomId: Long,
    val tierId: Int,
    var tierName: String,
    var minCannonLevel: Int,
    var maxCannonLevel: Int,
    val maxSeats: Int,
    val maxSpectators: Int,
) : ActorStateBase<FishSceneActorId> {
    // 场景绝对物理时钟（每 50ms Tick 递增 50，驱动子弹、冰冻、鱼潮、超时）
    var sceneTimeMs: Long = 0L

    // 鱼群运动时间轴（未冰冻时每拍递增 50，冰冻期间暂停不动）
    var motionTimeMs: Long = 0L

    // 冰冻截止场景时钟（<= sceneTimeMs 表示未处于冰冻状态）
    var freezeUntilSceneTimeMs: Long = 0L

    // 鱼潮阶段（0=Normal / 1=Warning / 2=Active）
    var tidePhase: Int = TIDE_PHASE_NORMAL

    // 当前或下一轮鱼潮阵型样式（1=双排波浪 / 2=螺旋圆环 / 3=双侧对冲）
    var tideStyle: Int = 1

    // 鱼潮当前阶段切换截止场景时钟
    var nextTideTransitionSceneTimeMs: Long = 0L

    // 常规刷鱼冷却截止场景时钟
    var nextNormalSpawnSceneTimeMs: Long = 0L

    // 下次 2 秒级时间同步广播的场景时钟
    var nextTimeSyncSceneTimeMs: Long = 2000L

    // 下次收益批量回写 Game 的场景时钟
    var nextRewardFlushSceneTimeMs: Long = 2000L

    // 房间全空起始场景时钟（-1 表示非空房）
    var emptySinceSceneTimeMs: Long = 0L

    // 房内自增实体序号
    var nextFishId: Long = 1L
    var nextBulletId: Long = 1L

    // 防积压 Tick 节拍序号与当前定时协程句柄
    var tickSeq: Long = 0L
    var tickJob: Job? = null

    // 房间是否已关闭（销毁或停服时置 true）
    var closed: Boolean = false

    // 4 个固定炮台座位（索引 0..3，空位为 null）
    val seatIndex2SeatStateArray: Array<FishSeatState?> = arrayOfNulls(4)

    // 观战玩家索引：playerId -> 观战状态
    val playerId2SpectatorMap: LinkedHashMap<Long, FishSpectatorState> = LinkedHashMap()

    // 存活鱼实体索引：fishId -> 鱼实体
    val fishId2FishEntityMap: LinkedHashMap<Long, FishEntityState> = LinkedHashMap()

    // 在飞子弹索引：bulletId -> 子弹实体
    val bulletId2FishBulletMap: LinkedHashMap<Long, FishBulletState> = LinkedHashMap()

    // 房间近期聊天消息缓存（最多 50 条）
    val recentChatList: ArrayDeque<ChatMessage> = ArrayDeque()

    fun seatedCount(): Int {
        var count = 0
        for (seatState in seatIndex2SeatStateArray) {
            if (seatState != null) {
                count++
            }
        }
        return count
    }

    fun spectatorCount(): Int {
        return playerId2SpectatorMap.size
    }

    fun totalPlayerCount(): Int {
        return seatedCount() + spectatorCount()
    }

    fun findSeatByPlayerId(playerId: Long): FishSeatState? {
        for (seatState in seatIndex2SeatStateArray) {
            if (seatState != null && seatState.playerId == playerId) {
                return seatState
            }
        }
        return null
    }

    fun findFirstEmptySeat(): Int {
        for (seatIndex in seatIndex2SeatStateArray.indices) {
            if (seatIndex2SeatStateArray[seatIndex] == null) {
                return seatIndex
            }
        }
        return -1
    }

    fun containsPlayer(playerId: Long): Boolean {
        return findSeatByPlayerId(playerId) != null || playerId2SpectatorMap.containsKey(playerId)
    }

    fun isFrozen(): Boolean {
        return freezeUntilSceneTimeMs > sceneTimeMs
    }

    fun cancelTickJob() {
        tickJob?.cancel()
        tickJob = null
    }

    companion object {
        const val TIDE_PHASE_NORMAL = 0
        const val TIDE_PHASE_WARNING = 1
        const val TIDE_PHASE_ACTIVE = 2
    }
}
