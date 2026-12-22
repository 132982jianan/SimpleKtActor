package game.insight.modules.cluster.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.insight.modules.cluster.InsightClusterService
import game.insight.modules.cluster.model.ClusterNodeStatusResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：列出集群节点及各节点的运行状态。
 */
@HttpEndpoint(HttpVerb.GET)
object ListNodesController : IResourceHandler<ListNodesController.Path, Unit, List<ClusterNodeStatusResponse>> {
    private val insightClusterService: InsightClusterService
        get() = SingletonFactory.getInst(InsightClusterService::class.java)

    @Serializable
    @Resource("/api/nodes")
    class Path

    /*
     功能：处理查询集群节点列表的 HTTP 请求并返回各节点运行状态。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, requestBody: Unit): List<ClusterNodeStatusResponse> {
        return insightClusterService.callAllDaemonNodeStatus()
    }
}
