package game.common.nacos

import com.alibaba.nacos.api.naming.listener.Event
import com.alibaba.nacos.api.naming.listener.EventListener
import com.alibaba.nacos.api.naming.listener.NamingEvent
import com.alibaba.nacos.api.naming.pojo.Instance
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

private val logger = KotlinLogging.logger {}

/**
 * Nacos 服务发现管理器（参考 OC/SLM NacosServiceDiscovery）：
 * 监听各 NodeKind 的健康实例变化，提供健康实例轮询与变更订阅。
 */
object NacosServiceDiscovery {
    fun interface Subscriber {
        fun onNodesChanged(kind: NodeKind)
    }

    private val nodeKind2NodeInfoMap = ConcurrentHashMap<NodeKind, Map<NodeId, NodeInfo>>()
    private val nodeKind2SubscriberListMap = ConcurrentHashMap<NodeKind, CopyOnWriteArrayList<Subscriber>>()
    private val nodeKind2RoundRobinCounterMap = ConcurrentHashMap<NodeKind, AtomicInteger>()

    suspend fun start(kinds: List<NodeKind> = NodeKind.entries) {
        val naming = NacosClient.namingService ?: throw IllegalStateException("Nacos NamingService 未初始化")
        val group = NacosClient.config.group
        for (kind in kinds) {
            val initialInstances = NacosClient.awaitStartup("查询 $kind 节点") {
                naming.getAllInstances(kind.name, group)
            }
            refreshInstances(kind, initialInstances)

            val listener = object : EventListener {
                override fun onEvent(event: Event) {
                    if (event is NamingEvent) {
                        refreshInstances(kind, event.instances)
                    }
                }
            }
            NacosClient.awaitStartup("订阅 $kind 节点") {
                naming.subscribe(kind.name, group, listener)
            }
        }
        logger.info { "Nacos 服务发现启动完成，监听类型: ${kinds.joinToString()}" }
    }

    private fun refreshInstances(kind: NodeKind, instances: List<Instance>) {
        val nodeId2HealthyNodeInfoMap = linkedMapOf<NodeId, NodeInfo>()
        for (nacosInstance in instances) {
            if (!nacosInstance.isHealthy || !nacosInstance.isEnabled || nacosInstance.weight <= 0.0) {
                continue
            }
            val nodeInfo = NodeInfo.fromNacosInstance(kind, nacosInstance) ?: continue
            nodeId2HealthyNodeInfoMap[nodeInfo.nodeId] = nodeInfo
        }
        nodeKind2NodeInfoMap[kind] = nodeId2HealthyNodeInfoMap.toMap()
        logger.debug {
            "Nacos 实例刷新: kind=$kind, healthyCount=${nodeId2HealthyNodeInfoMap.size}, ids=${nodeId2HealthyNodeInfoMap.keys}"
        }
        val nodeSubscribers = nodeKind2SubscriberListMap[kind]
        if (nodeSubscribers != null) {
            for (subscriber in nodeSubscribers) {
                // [BUGFIX] 隔离单个订阅者回调异常，避免一个订阅者抛错导致后续 NodeSubscriber 收不到节点变更通知。
                try {
                    subscriber.onNodesChanged(kind)
                } catch (ex: Throwable) {
                    logger.error(ex) { "Nacos 节点变更回调异常: kind=$kind, subscriber=${subscriber.javaClass.name}" }
                }
            }
        }
    }

    fun subscribe(kind: NodeKind, subscriber: Subscriber) {
        nodeKind2SubscriberListMap.computeIfAbsent(kind) { CopyOnWriteArrayList() }.add(subscriber)
    }

    fun getNodes(kind: NodeKind): Map<NodeId, NodeInfo> {
        return nodeKind2NodeInfoMap[kind] ?: emptyMap()
    }

    fun getNode(kind: NodeKind, nodeId: NodeId): NodeInfo? {
        return nodeKind2NodeInfoMap[kind]?.get(nodeId)
    }

    /**
     * 按轮询方式选择一个健康节点（用于 Room 节点分配等）。
     */
    fun chooseRoundRobin(kind: NodeKind): NodeInfo? {
        val healthyNodesById = getNodes(kind).values.sortedBy { it.nodeId.id }
        if (healthyNodesById.isEmpty()) {
            return null
        }
        val roundRobinCounter = nodeKind2RoundRobinCounterMap.computeIfAbsent(kind) { AtomicInteger(0) }
        val nextNodeIndex = (roundRobinCounter.getAndIncrement() and Int.MAX_VALUE) % healthyNodesById.size
        return healthyNodesById[nextNodeIndex]
    }

    /**
     * 获取唯一节点（如 center），返回按 id 排序后的第一个健康实例。
     */
    fun chooseSingle(kind: NodeKind): NodeInfo? {
        return getNodes(kind).values.minByOrNull { it.nodeId.id }
    }
}
