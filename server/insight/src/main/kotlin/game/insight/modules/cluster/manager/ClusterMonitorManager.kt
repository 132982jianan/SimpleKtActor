package game.insight.modules.cluster.manager

import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.insight.modules.cluster.model.ClusterNodeStatusResponse
import game.rpc.proto.DaemonNodeStatusAsk

/*
 功能：集群节点健康状态、逻辑时钟与 JVM 内存巡检管理器。
 */
object ClusterMonitorManager : IService {
    /*
     功能：采集 Nacos 全部注册节点的实时运行指标。
     */
    suspend fun callAllDaemonNodeStatus(): List<ClusterNodeStatusResponse> {
        // 1. 构造状态巡检请求并准备汇总列表
        val nodeStatusRequest = DaemonNodeStatusAsk.getDefaultInstance()
        val nodeStatuses = mutableListOf<ClusterNodeStatusResponse>()

        // 2. 遍历所有节点类型，从 Nacos 拉取注册实例并并发采集 Daemon 状态指标
        for (kind in NodeKind.entries) {
            val nodeId2DiscoveredNodeInfoMap = NacosServiceDiscovery.getNodes(kind)
            val nodeId2StatusResultMap = Cluster.callAllDaemon(kind) { stub ->
                stub.nodeStatus(nodeStatusRequest)
            }
            // 3. 逐节点组装在线运行指标或不可达兜底状态
            for ((nodeId, nodeInfo) in nodeId2DiscoveredNodeInfoMap) {
                val statusResponse = nodeId2StatusResultMap[nodeId]?.getOrNull()
                val rpcErrorMessage = nodeId2StatusResultMap[nodeId]?.exceptionOrNull()?.message ?: ""
                val publicPort = if (nodeInfo.publicWsPort > 0) {
                    nodeInfo.publicWsPort
                } else {
                    nodeInfo.publicHttpPort
                }
                if (statusResponse != null) {
                    nodeStatuses.add(
                        ClusterNodeStatusResponse(
                            nodeKind = kind.name,
                            nodeId = nodeId.id,
                            processName = nodeInfo.processName,
                            privateIp = nodeInfo.privateIp,
                            privateRpcPort = nodeInfo.privateRpcPort,
                            publicIp = nodeInfo.publicIp,
                            publicPort = publicPort,
                            reachable = true,
                            startInstant = statusResponse.startInstant,
                            systemTimeMillis = statusResponse.systemTimeMillis,
                            gameTimeMillis = statusResponse.gameTimeMillis,
                            offsetMillis = statusResponse.offsetMillis,
                            usedMemoryMb = statusResponse.usedMemoryMb,
                            maxMemoryMb = statusResponse.maxMemoryMb,
                            availableProcessors = statusResponse.availableProcessors,
                        ),
                    )
                } else {
                    nodeStatuses.add(
                        ClusterNodeStatusResponse(
                            nodeKind = kind.name,
                            nodeId = nodeId.id,
                            processName = nodeInfo.processName,
                            privateIp = nodeInfo.privateIp,
                            privateRpcPort = nodeInfo.privateRpcPort,
                            publicIp = nodeInfo.publicIp,
                            publicPort = publicPort,
                            reachable = false,
                            startInstant = nodeInfo.startInstant,
                            systemTimeMillis = 0L,
                            gameTimeMillis = 0L,
                            offsetMillis = -1L,
                            usedMemoryMb = 0L,
                            maxMemoryMb = 0L,
                            availableProcessors = 0,
                            error = rpcErrorMessage.ifBlank { "RPC 不可达" },
                        ),
                    )
                }
            }
        }
        // 4. 按节点类型与节点编号排序返回
        return nodeStatuses.sortedWith(compareBy({ it.nodeKind }, { it.nodeId }))
    }
}
