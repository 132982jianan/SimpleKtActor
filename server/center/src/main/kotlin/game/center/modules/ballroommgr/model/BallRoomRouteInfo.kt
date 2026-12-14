package game.center.modules.ballroommgr.model

import game.common.nacos.NodeId

/**
 * 单个活跃球球大作战房间的纯内存路由记录。
 */
data class BallRoomRouteInfo(
    val roomId: Long,
    val roomNodeId: NodeId,
    val tierId: Int,
    val playerIdSet: LinkedHashSet<Long> = linkedSetOf(),
)
