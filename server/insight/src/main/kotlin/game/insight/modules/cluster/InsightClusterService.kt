package game.insight.modules.cluster

import com.google.gson.Gson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import game.common.service.IService
import game.common.service.SingletonFactory
import game.insight.modules.cluster.manager.ClusterConfigManager
import game.insight.modules.cluster.manager.ClusterMonitorManager
import game.insight.modules.cluster.model.ClusterNodeStatusResponse
import game.insight.modules.cluster.model.NodeConfigReloadResponse

/*
 功能：Insight 集群巡检与配置热重载模块的唯一对外服务入口。
 */
object InsightClusterService : IService {
    private val gson = Gson()

    // 集群节点状态巡检管理器
    private val clusterMonitorManager: ClusterMonitorManager
        get() = SingletonFactory.getInst(ClusterMonitorManager::class.java)

    // 集群配置查询与热重载管理器
    private val clusterConfigManager: ClusterConfigManager
        get() = SingletonFactory.getInst(ClusterConfigManager::class.java)

    /*
     功能：采集集群所有节点的运行状态与逻辑时钟信息。
     */
    suspend fun callAllDaemonNodeStatus(): List<ClusterNodeStatusResponse> {
        return clusterMonitorManager.callAllDaemonNodeStatus()
    }

    /*
     功能：查询当前全局配置快照。
     */
    fun getGlobalConfig(): JsonObject {
        // Luban 生成的 Java 类未声明 kotlinx 序列化器，保留导出表中的全部字段。
        return Json.parseToJsonElement(gson.toJson(clusterConfigManager.getGlobalConfig())).jsonObject
    }

    /*
     功能：触发全集群 Luban 配置热重载。
     */
    suspend fun callAllDaemonReloadConfig(): List<NodeConfigReloadResponse> {
        return clusterConfigManager.callAllDaemonReloadConfig()
    }
}
