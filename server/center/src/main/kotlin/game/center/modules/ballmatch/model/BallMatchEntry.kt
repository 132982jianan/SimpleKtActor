package game.center.modules.ballmatch.model

import game.common.nacos.NodeId
import game.proto.PlayerBrief

/**
 * 球球大作战匹配队列中的单个玩家候场条目。
 */
data class BallMatchEntry(
    val brief: PlayerBrief,
    val gameNodeId: NodeId,
    val tierId: Int,
    val boostMass: Int,
    val entryBeans: Long,
    val joinedAtMs: Long,
)
