package game.center.modules.mobaroommgr.model

import game.common.nacos.NodeId

/**
 * 英雄峡谷进行中对局的纯内存路由信息。
 */
data class MobaRoomRouteInfo(
    val roomId: Long,
    val roomNodeId: NodeId,
    val modeType: Int,
    val humanPlayerIds: Set<Long>,
)
