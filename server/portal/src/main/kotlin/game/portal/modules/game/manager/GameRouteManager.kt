package game.portal.modules.game.manager

import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeKind
import game.common.service.IService
import game.portal.modules.game.model.GameAddressResponse
import game.portal.modules.game.model.HealthResponse

/*
 功能：Portal 游戏节点路由与集群健康状态查询管理器。
 */
object GameRouteManager : IService {
    /*
     功能：采集当前 Nacos 中各业务节点存活数量。
     */
    fun getHealthStatus(): HealthResponse {
        val nodeId2GameNodeInfoMap = NacosServiceDiscovery.getNodes(NodeKind.game)
        val nodeId2CenterNodeInfoMap = NacosServiceDiscovery.getNodes(NodeKind.center)
        val nodeId2RoomNodeInfoMap = NacosServiceDiscovery.getNodes(NodeKind.room)
        val nodeId2SlgNodeInfoMap = NacosServiceDiscovery.getNodes(NodeKind.slg)
        return HealthResponse(
            status = "ok",
            gameCount = nodeId2GameNodeInfoMap.size,
            centerCount = nodeId2CenterNodeInfoMap.size,
            roomCount = nodeId2RoomNodeInfoMap.size,
            slgCount = nodeId2SlgNodeInfoMap.size,
        )
    }

    /*
     功能：校验核心节点（Game/Center/Room/SLG）全部存活后，按节点编号轮询选择一个 Game 地址。
     */
    fun selectGameAddress(): GameAddressResponse {
        val nodeId2CenterNodeInfoMap = NacosServiceDiscovery.getNodes(NodeKind.center)
        val nodeId2RoomNodeInfoMap = NacosServiceDiscovery.getNodes(NodeKind.room)
        val nodeId2SlgNodeInfoMap = NacosServiceDiscovery.getNodes(NodeKind.slg)

        if (nodeId2CenterNodeInfoMap.isEmpty() || nodeId2RoomNodeInfoMap.isEmpty() || nodeId2SlgNodeInfoMap.isEmpty()) {
            return GameAddressResponse()
        }

        val selectedGameNode = NacosServiceDiscovery.chooseRoundRobin(NodeKind.game) ?: return GameAddressResponse()
        return GameAddressResponse(
            ip = selectedGameNode.publicIp,
            port = selectedGameNode.publicWsPort,
        )
    }
}
