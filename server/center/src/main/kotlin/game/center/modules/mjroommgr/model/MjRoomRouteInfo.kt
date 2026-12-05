package game.center.modules.mjroommgr.model

import game.common.nacos.NodeId

/**
 * 单个进行中经典麻将房间的路由元数据。
 */
data class MjRoomRouteInfo(
    val roomId: Long,
    val roomNodeId: NodeId,
    val tierId: Int,
    val playerIds: List<Long>,
)
