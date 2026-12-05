package game.common.nacos

import com.alibaba.nacos.api.naming.pojo.Instance
import game.common.config.NetConfig

/**
 * 注册到 Nacos 的进程级节点元数据信息（参考 SLM/OC NodeInfo 设计）。
 */
data class NodeInfo(
    val kind: NodeKind,
    val nodeId: NodeId,
    val privateIp: String,
    val privateRpcPort: Int,
    val publicIp: String,
    val publicWsPort: Int,
    val publicHttpPort: Int,
    val portOffset: Int,
    val startInstant: Long,
    val processName: String,
) {
    fun toNacosInstance(): Instance {
        val instance = Instance()
        instance.ip = privateIp
        instance.port = privateRpcPort
        instance.isEphemeral = true
        instance.isHealthy = true
        instance.isEnabled = true
        instance.weight = 1.0
        instance.metadata = mutableMapOf(
            "kind" to kind.name,
            "nodeId" to nodeId.id.toString(),
            "privateIp" to privateIp,
            "privateRpcPort" to privateRpcPort.toString(),
            "publicIp" to publicIp,
            "publicWsPort" to publicWsPort.toString(),
            "publicHttpPort" to publicHttpPort.toString(),
            "portOffset" to portOffset.toString(),
            "startInstant" to startInstant.toString(),
            "processName" to processName,
        )
        return instance
    }

    companion object {
        fun createLocal(kind: NodeKind, nodeId: NodeId, netConfig: NetConfig): NodeInfo {
            val privateIp = netConfig.resolvePrivateIp()
            val publicIp = netConfig.resolvePublicIp()
            val portOffset = netConfig.resolvePortOffset()
            val rpcPort = netConfig.rpcPort(kind, nodeId)
            val publicWsPort = netConfig.publicWsPort(kind, nodeId)
            val publicHttpPort = netConfig.publicHttpPort(kind, nodeId)
            val now = System.currentTimeMillis()
            return NodeInfo(
                kind = kind,
                nodeId = nodeId,
                privateIp = privateIp,
                privateRpcPort = rpcPort,
                publicIp = publicIp,
                publicWsPort = publicWsPort,
                publicHttpPort = publicHttpPort,
                portOffset = portOffset,
                startInstant = now,
                processName = "${kind.name}${nodeId.id}",
            )
        }

        fun fromNacosInstance(kind: NodeKind, instance: Instance): NodeInfo? {
            val meta = instance.metadata ?: return null
            val nodeIdInt = meta["nodeId"]?.toIntOrNull() ?: return null
            val privateIp = meta["privateIp"] ?: instance.ip
            val privateRpcPort = meta["privateRpcPort"]?.toIntOrNull() ?: instance.port
            val publicIp = meta["publicIp"] ?: privateIp
            val publicWsPort = meta["publicWsPort"]?.toIntOrNull() ?: 0
            val publicHttpPort = meta["publicHttpPort"]?.toIntOrNull() ?: 0
            val portOffset = meta["portOffset"]?.toIntOrNull() ?: 0
            val startInstant = meta["startInstant"]?.toLongOrNull() ?: 0L
            val processName = meta["processName"] ?: "${kind.name}$nodeIdInt"
            return NodeInfo(
                kind = kind,
                nodeId = NodeId(nodeIdInt),
                privateIp = privateIp,
                privateRpcPort = privateRpcPort,
                publicIp = publicIp,
                publicWsPort = publicWsPort,
                publicHttpPort = publicHttpPort,
                portOffset = portOffset,
                startInstant = startInstant,
                processName = processName,
            )
        }
    }
}
