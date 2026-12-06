package game.center.modules.gomokuroommgr.model

import game.common.nacos.NodeId

/*
 功能：单个活跃五子棋房间的纯内存路由信息数据模型。
 */
data class GomokuRoomRouteInfo(
    val roomId: Long,
    val roomNodeId: NodeId,
    val playerIds: List<Long>,
)
