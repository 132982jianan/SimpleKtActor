package game.center.modules.roommgr.model

import game.common.nacos.NodeId

/*
 功能：单个活跃对局房间的纯内存路由信息数据模型。
 */
data class RoomRouteInfo(
    val roomId: Long,
    val roomNodeId: NodeId,
    val playerIds: List<Long>,
)
