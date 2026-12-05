package game.common.lifecycle

import game.common.nacos.NodeId
import game.common.nacos.NodeKind

/*
 功能：各服务节点统一启动与停服接口契约。
 */
interface IServerStart {
    // 节点类型标识
    val kind: NodeKind

    /*
     功能：按节点编号启动服务。
     */
    suspend fun start(nodeId: NodeId)

    /*
     功能：优雅关闭服务并释放资源。
     */
    suspend fun stop()
}
