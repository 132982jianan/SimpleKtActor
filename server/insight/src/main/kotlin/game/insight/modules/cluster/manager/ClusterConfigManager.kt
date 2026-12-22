package game.insight.modules.cluster.manager

import game.common.modules.config.module.GlobalConfigModule
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.xls.GlobalConfig
import game.insight.modules.cluster.model.NodeConfigReloadResponse
import game.rpc.proto.DaemonReloadConfigAsk

/*
 功能：集群全局配置查询与全服 Luban 配置热重载管理器。
 */
object ClusterConfigManager : IService {
    /*
     功能：获取本节点当前生效的全局配置快照。
     */
    fun getGlobalConfig(): GlobalConfig {
        return GlobalConfigModule.global
    }

    /*
     功能：向全集群节点广播配置热重载指令并汇总结果。
     */
    suspend fun callAllDaemonReloadConfig(): List<NodeConfigReloadResponse> {
        // 1. 构造空重载请求并初始化结果集合
        val reloadRequest = DaemonReloadConfigAsk.getDefaultInstance()
        val reloadResults = mutableListOf<NodeConfigReloadResponse>()
        // 2. 遍历所有节点类型，广播配置热重载 RPC 并记录每个节点的成功或异常结果
        for (kind in NodeKind.entries) {
            val nodeId2ReloadResultMap = Cluster.callAllDaemon(kind) { stub ->
                stub.reloadConfig(reloadRequest)
            }
            for ((nodeId, rpcResult) in nodeId2ReloadResultMap) {
                val reloadResponse = rpcResult.getOrNull()
                if (reloadResponse != null) {
                    reloadResults.add(
                        NodeConfigReloadResponse(
                            nodeKind = kind.name,
                            nodeId = nodeId.id,
                            ok = reloadResponse.ok,
                            message = reloadResponse.message,
                        ),
                    )
                } else {
                    reloadResults.add(
                        NodeConfigReloadResponse(
                            nodeKind = kind.name,
                            nodeId = nodeId.id,
                            ok = false,
                            message = rpcResult.exceptionOrNull()?.message ?: "节点不可达",
                        ),
                    )
                }
            }
        }
        // 3. 按节点类型与节点编号稳定排序后返回汇总结果
        return reloadResults.sortedWith(compareBy({ it.nodeKind }, { it.nodeId }))
    }
}
