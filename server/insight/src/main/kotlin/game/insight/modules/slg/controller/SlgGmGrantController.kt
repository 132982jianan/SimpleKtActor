package game.insight.modules.slg.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.insight.modules.slg.SlgInsightService
import game.insight.modules.slg.model.SlgGmGrantRequest
import game.insight.modules.slg.model.SlgGmGrantResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：运维定向发放 SLG 道具/资源/迁服令 HTTP 接口。
 */
@HttpEndpoint(HttpVerb.POST)
object SlgGmGrantController : IResourceHandler<SlgGmGrantController.Path, SlgGmGrantRequest, SlgGmGrantResponse> {
    private val slgInsightService: SlgInsightService
        get() = SingletonFactory.getInst(SlgInsightService::class.java)

    @Serializable
    @Resource("/api/slg/grant")
    class Path

    /*
     功能：处理运维发放 SLG 资源与道具的 HTTP 请求并返回发放结果。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, slgGmGrantRequest: SlgGmGrantRequest): SlgGmGrantResponse {
        return slgInsightService.grantItems(slgGmGrantRequest)
    }
}
