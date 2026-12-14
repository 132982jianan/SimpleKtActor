package game.room.modules.ball.actor

import game.common.actor.ActorStateBase
import game.proto.BallEatEvent
import game.proto.ChatMessage
import game.room.modules.ball.model.BallAoiGrid
import game.room.modules.ball.model.BallCellEntity
import game.room.modules.ball.model.BallPlayerEntity
import game.room.modules.ball.model.BallStaticEntity
import kotlinx.coroutines.Job

/*
 功能：单局球球大作战纯内存房间完整运行时状态（地图、倒计时、玩家/分身/静态实体、动态网格 AOI 与房间聊天）。
 */
class BallRoomActorState(
    val roomId: Long,
    val tierId: Int,
    val tierName: String,
    val mapSize: Int,
    val roundDurationSec: Int,
    val targetFoodCount: Int,
    val targetVirusCount: Int,
    val startPhysicalMs: Long,
    val endPhysicalMs: Long,
    val aoiGrid: BallAoiGrid,
    var tickSeq: Long = 0L,
    var nextEntityId: Long = 1L,
    var finished: Boolean = false,
    var lastRankSyncMs: Long = 0L,
    var nextVirusRespawnMs: Long = 0L,
    var tickJob: Job? = null,
    val playerId2EntityMap: LinkedHashMap<Long, BallPlayerEntity> = linkedMapOf(),
    val entityId2CellMap: LinkedHashMap<Long, BallCellEntity> = linkedMapOf(),
    val entityId2StaticMap: LinkedHashMap<Long, BallStaticEntity> = linkedMapOf(),
    val pendingEatEvents: ArrayList<BallEatEvent> = arrayListOf(),
    val chatHistory: ArrayDeque<ChatMessage> = ArrayDeque(),
) : ActorStateBase<BallRoomActorId> {
    fun allocateEntityId(): Long {
        val allocated = nextEntityId
        nextEntityId++
        return allocated
    }
}
