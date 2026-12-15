package game.common.config

import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import kotlinx.serialization.Serializable
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 节点网络与端口基准配置（严格遵循 SLM 按同类型节点 --id 自增端口规则）：
 * - privateRpcPort = baseRpcPort + id - 1
 * - publicPort = basePublicPort + portOffset + id - 1
 * - localListenPort = basePublicPort + id - 1
 */
@Serializable
data class NetConfig(
    val privateIpEnv: String = "RPC_CONFIG_PRIVATE_IP",
    val publicIpEnv: String = "RPC_CONFIG_PUBLIC_IP",
    val portOffsetEnv: String = "RPC_CONFIG_PORT_OFFSET",
    val portalHttpBasePort: Int = 20000,
    val portalRpcBasePort: Int = 21000,
    val gameWsBasePort: Int = 20100,
    val gameRpcBasePort: Int = 21200,
    val centerRpcBasePort: Int = 21300,
    val roomRpcBasePort: Int = 21400,
    val insightHttpBasePort: Int = 20900,
    val insightRpcBasePort: Int = 21500,
    val slgRpcBasePort: Int = 21600,
) {
    fun resolvePrivateIp(): String {
        val fromEnv = System.getenv(privateIpEnv)?.takeIf { it.isNotBlank() }
        if (fromEnv != null) {
            return fromEnv
        }
        return detectLocalIpv4() ?: "127.0.0.1"
    }

    fun resolvePublicIp(): String {
        val fromEnv = System.getenv(publicIpEnv)?.takeIf { it.isNotBlank() }
        if (fromEnv != null) {
            return fromEnv
        }
        return resolvePrivateIp()
    }

    fun resolvePortOffset(): Int {
        return System.getenv(portOffsetEnv)?.toIntOrNull() ?: 0
    }

    fun rpcPort(kind: NodeKind, nodeId: NodeId): Int {
        val base = when (kind) {
            NodeKind.portal -> portalRpcBasePort
            NodeKind.game -> gameRpcBasePort
            NodeKind.center -> centerRpcBasePort
            NodeKind.room -> roomRpcBasePort
            NodeKind.slg -> slgRpcBasePort
            NodeKind.insight -> insightRpcBasePort
        }
        return base + nodeId.id - 1
    }

    fun publicWsPort(kind: NodeKind, nodeId: NodeId): Int {
        val offset = resolvePortOffset()
        return when (kind) {
            NodeKind.game -> gameWsBasePort + offset + nodeId.id - 1
            else -> 0
        }
    }

    fun publicHttpPort(kind: NodeKind, nodeId: NodeId): Int {
        val offset = resolvePortOffset()
        return when (kind) {
            NodeKind.portal -> portalHttpBasePort + offset + nodeId.id - 1
            NodeKind.insight -> insightHttpBasePort + offset + nodeId.id - 1
            else -> 0
        }
    }

    fun listenWsPort(nodeId: NodeId): Int {
        return gameWsBasePort + nodeId.id - 1
    }

    fun listenHttpPort(kind: NodeKind, nodeId: NodeId): Int {
        val base = when (kind) {
            NodeKind.portal -> portalHttpBasePort
            NodeKind.insight -> insightHttpBasePort
            else -> throw IllegalArgumentException("节点类型 $kind 不监听 HTTP 端口")
        }
        return base + nodeId.id - 1
    }

    private fun detectLocalIpv4(): String? {
        val prefixes = listOf("172.", "192.", "10.")
        val candidates = mutableListOf<String>()
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
        while (interfaces.hasMoreElements()) {
            val nic = interfaces.nextElement()
            if (!nic.isUp || nic.isLoopback || nic.isVirtual) {
                continue
            }
            val addrs = nic.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    candidates.add(addr.hostAddress)
                }
            }
        }
        for (prefix in prefixes) {
            val matched = candidates.firstOrNull { it.startsWith(prefix) }
            if (matched != null) {
                return matched
            }
        }
        return candidates.firstOrNull()
    }
}
