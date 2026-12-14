package game.room.modules.ball.model

import game.common.nacos.NodeId

/**
 * 房内单个参战玩家（真人或纯内存 AI）的控制、视野、复活与战绩状态。
 */
class BallPlayerEntity(
    val playerId: Long,
    val nickname: String,
    val colorIndex: Int,
    val isBot: Boolean,
    val aiPersonality: Int, // 0=发育型 1=猎手型 2=稳健型
    var online: Boolean,
    var aiTakeover: Boolean,
    var gameNodeId: NodeId?,
    val entryBeans: Long = 0L,
    val boostMass: Int = 0,
    var dirX: Float = 1f,
    var dirY: Float = 0f,
    var speedRatio: Float = 0f,
    var lastSplitMs: Long = 0L,
    var lastEjectMs: Long = 0L,
    var isDead: Boolean = false,
    var respawnAtMs: Long = 0L,
    var killCount: Int = 0,
    var deathCount: Int = 0,
    var foodCount: Int = 0,
    var maxMass: Int = 0,
    var lastCenterX: Float = 0f,
    var lastCenterY: Float = 0f,
    val cellIdSet: LinkedHashSet<Long> = linkedSetOf(),
    var lastVisibleEntityIdSet: HashSet<Long> = hashSetOf(),
)
