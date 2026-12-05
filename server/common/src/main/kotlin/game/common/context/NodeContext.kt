package game.common.context

import game.common.nacos.NodeId
import game.common.nacos.NodeInfo
import game.common.nacos.NodeKind

/**
 * 全进程节点统一运行上下文：由 CommonStart 在启动早期初始化，供各节点模块以固定入口获取本进程节点信息。
 */
object NodeContext {
    // 当前进程节点类型（portal / game / center / room / insight）
    @Volatile
    lateinit var selfNodeKind: NodeKind
        private set

    // 当前进程节点编号
    @Volatile
    lateinit var selfNodeId: NodeId
        private set

    // 当前进程完整节点元信息（含内网/公网 IP、端口、启动时间与进程名）
    @Volatile
    lateinit var selfNodeInfo: NodeInfo
        private set

    // 本进程数字编号便捷读取
    val selfNodeIdValue: Int
        get() = selfNodeId.id

    // 本进程名称便捷读取（如 game1 / center1 / room1）
    val processName: String
        get() = if (::selfNodeInfo.isInitialized) {
            selfNodeInfo.processName
        } else {
            "${selfNodeKind.name}${selfNodeId.id}"
        }

    fun isIdentityInitialized(): Boolean {
        return ::selfNodeKind.isInitialized && ::selfNodeId.isInitialized
    }

    fun isNodeInfoInitialized(): Boolean {
        return ::selfNodeInfo.isInitialized
    }

    fun initIdentity(kind: NodeKind, nodeId: NodeId) {
        selfNodeKind = kind
        selfNodeId = nodeId
    }

    fun initNodeInfo(nodeInfo: NodeInfo) {
        selfNodeKind = nodeInfo.kind
        selfNodeId = nodeInfo.nodeId
        selfNodeInfo = nodeInfo
    }
}
