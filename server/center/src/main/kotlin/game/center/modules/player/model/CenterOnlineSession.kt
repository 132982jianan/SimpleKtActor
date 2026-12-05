package game.center.modules.player.model

import game.common.nacos.NodeId
import game.proto.PlayerBrief

/*
 功能：Center 内存维护的在线玩家会话记录数据模型。
 */
data class CenterOnlineSession(
    val brief: PlayerBrief,
    val gameNodeId: NodeId,
    val lastActiveAt: Long,
)
