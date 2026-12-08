package game.common.nacos

import game.common.rpc.RpcClient
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

private val logger = KotlinLogging.logger {}

/**
 * 节点 gRPC 连接池订阅器（参考 OC NodeSubscriber）：
 * 订阅指定 NodeKind 的 Nacos 变化，懒刷新并复用未变更节点的 ManagedChannel，自动释放已下线节点连接。
 */
class NodeSubscriber(val nodeKind: NodeKind) {
    private data class CachedNode(
        val nodeInfo: NodeInfo,
        val client: RpcClient,
    )

    private val nodeId2CachedNodeMap = ConcurrentHashMap<NodeId, CachedNode>()
    private val refreshNeeded = AtomicBoolean(true)
    private val refreshLock = Any()

    init {
        NacosServiceDiscovery.subscribe(nodeKind) {
            refreshNeeded.set(true)
        }
    }

    private fun ensureFresh() {
        if (!refreshNeeded.get()) {
            return
        }
        synchronized(refreshLock) {
            if (!refreshNeeded.compareAndSet(true, false)) {
                return
            }
            val nodeId2DiscoveredNodeInfoMap = NacosServiceDiscovery.getNodes(nodeKind)
            val offlineNodeIds = nodeId2CachedNodeMap.keys.filter { it !in nodeId2DiscoveredNodeInfoMap.keys }
            for (offlineNodeId in offlineNodeIds) {
                val removedConnection = nodeId2CachedNodeMap.remove(offlineNodeId)
                if (removedConnection != null) {
                    logger.info { "移除已下线节点 gRPC 连接: ${removedConnection.nodeInfo.processName}" }
                    removedConnection.client.close()
                }
            }
            for ((nodeId, nodeInfo) in nodeId2DiscoveredNodeInfoMap) {
                val cachedConnection = nodeId2CachedNodeMap[nodeId]
                val sameEndpoint = cachedConnection != null &&
                    cachedConnection.nodeInfo.privateIp == nodeInfo.privateIp &&
                    cachedConnection.nodeInfo.privateRpcPort == nodeInfo.privateRpcPort &&
                    cachedConnection.nodeInfo.startInstant == nodeInfo.startInstant
                if (sameEndpoint) {
                    continue
                }
                // [BUGFIX] 先创建并替换新连接再关闭旧连接，防止创建 RpcClient 异常时 Map 中残留已关闭的失效连接。
                val newClient = RpcClient(nodeInfo.privateIp, nodeInfo.privateRpcPort, nodeInfo.processName)
                nodeId2CachedNodeMap[nodeId] = CachedNode(nodeInfo, newClient)
                cachedConnection?.client?.close()
                logger.info { "建立节点 gRPC 连接: ${nodeInfo.processName} -> ${nodeInfo.privateIp}:${nodeInfo.privateRpcPort}" }
            }
        }
    }

    fun getRpcClient(nodeId: NodeId): RpcClient? {
        ensureFresh()
        return nodeId2CachedNodeMap[nodeId]?.client
    }

    fun getAllClients(): Map<NodeId, RpcClient> {
        ensureFresh()
        return nodeId2CachedNodeMap.mapValues { it.value.client }
    }

    fun getSingleClient(): RpcClient? {
        val node = NacosServiceDiscovery.chooseSingle(nodeKind) ?: return null
        return getRpcClient(node.nodeId)
    }
}
