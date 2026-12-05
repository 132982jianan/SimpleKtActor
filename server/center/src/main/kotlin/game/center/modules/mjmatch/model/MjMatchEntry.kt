package game.center.modules.mjmatch.model

import game.common.nacos.NodeId
import game.proto.PlayerBrief

/**
 * 经典麻将单场次排队条目。
 */
data class MjMatchEntry(
    val brief: PlayerBrief,
    val gameNodeId: NodeId,
    val tierId: Int,
    val joinAt: Long,
)
