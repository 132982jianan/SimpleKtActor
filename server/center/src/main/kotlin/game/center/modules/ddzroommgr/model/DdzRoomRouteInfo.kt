package game.center.modules.ddzroommgr.model

import game.common.nacos.NodeId

/**
 * Center 内存中缓存的单个斗地主房间路由信息。
 */
data class DdzRoomRouteInfo(
    val roomId: Long,
    val roomNodeId: NodeId,
    val tierId: Int,
    val playerIds: List<Long>,
)
