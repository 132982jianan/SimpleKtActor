package game.center.modules.ddzmatch.model

import game.common.nacos.NodeId
import game.proto.PlayerBrief

/**
 * 斗地主匹配队列中的单个等待玩家条目。
 */
data class DdzMatchEntry(
    val brief: PlayerBrief,
    val gameNodeId: NodeId,
    val tierId: Int,
    val joinAt: Long,
)
