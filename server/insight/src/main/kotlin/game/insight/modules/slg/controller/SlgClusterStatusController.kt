package game.insight.modules.slg.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.insight.modules.slg.SlgInsightService
import game.insight.modules.slg.model.SlgClusterStatusResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：查询全集群 SLG 大地图节点负载与跨服 KvK 当前阶段 HTTP 接口。
 */
@HttpEndpoint(HttpVerb.GET)
object SlgClusterStatusController : IResourceHandler<SlgClusterStatusController.Path, Unit, SlgClusterStatusResponse> {
    private val slgInsightService: SlgInsightService
        get() = SingletonFactory.getInst(SlgInsightService::class.java)

    @Serializable
    @Resource("/api/slg/status")
    class Path

    /*
     功能：处理查询 SLG 集群节点负载与 KvK 阶段状态的 HTTP 请求。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, requestBody: Unit): SlgClusterStatusResponse {
        return slgInsightService.getClusterStatus()
    }
}
