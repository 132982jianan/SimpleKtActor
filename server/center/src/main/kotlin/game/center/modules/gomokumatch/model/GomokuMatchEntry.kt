package game.center.modules.gomokumatch.model

import game.common.nacos.NodeId
import game.proto.PlayerBrief

/*
 功能：五子棋匹配队列中的单条玩家排队条目数据模型。
 */
data class GomokuMatchEntry(
    val brief: PlayerBrief,
    val gameNodeId: NodeId,
    val joinAt: Long,
)
