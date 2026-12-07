package game.center.modules.mobamatch.model

import game.common.nacos.NodeId
import game.proto.PlayerBrief

/**
 * 5v5 真人公共匹配等待队列中的单个玩家记录。
 */
data class MobaMatchEntry(
    val playerId: Long,
    val gameNodeId: NodeId,
    val brief: PlayerBrief,
    val entryFeeBeans: Long,
    val queuedAtMs: Long,
)
