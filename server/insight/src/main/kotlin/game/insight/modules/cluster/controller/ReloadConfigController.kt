package game.insight.modules.cluster.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.insight.modules.cluster.InsightClusterService
import game.insight.modules.cluster.model.NodeConfigReloadResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：请求各节点重新加载配置并返回逐节点结果。
 */
@HttpEndpoint(HttpVerb.POST)
object ReloadConfigController : IResourceHandler<ReloadConfigController.Path, Unit, List<NodeConfigReloadResponse>> {
    private val insightClusterService: InsightClusterService
        get() = SingletonFactory.getInst(InsightClusterService::class.java)

    @Serializable
    @Resource("/api/config/reload")
    class Path

    override suspend fun handlerCall(ctx: RoutingContext, path: Path, req: Unit): List<NodeConfigReloadResponse> {
        return insightClusterService.callAllDaemonReloadConfig()
    }
}
