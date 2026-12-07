package game.center.modules.mobaroommgr.model

import game.common.nacos.NodeId
import game.proto.PlayerBrief

/**
 * 好友约战备战厅中已入座的真人席位记录。
 */
data class MobaCustomSeatEntry(
    val seat: Int,
    val playerId: Long,
    val gameNodeId: NodeId,
    val brief: PlayerBrief,
)
