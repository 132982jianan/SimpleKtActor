package game.center.modules.match.model

import game.common.nacos.NodeId
import game.proto.PlayerBrief

/*
 功能：匹配队列中的单条玩家排队条目数据模型。
 */
data class MatchEntry(
    val brief: PlayerBrief,
    val gameNodeId: NodeId,
    val joinAt: Long,
)
