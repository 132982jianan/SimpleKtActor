package game.insight.modules.slg.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.insight.modules.slg.SlgInsightService
import game.insight.modules.slg.model.SlgKvkPhaseRequest
import game.insight.modules.slg.model.SlgKvkPhaseResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：运维热控推进或重置跨服 KvK 赛季阶段 HTTP 接口。
 */
@HttpEndpoint(HttpVerb.POST)
object SlgKvkPhaseController : IResourceHandler<SlgKvkPhaseController.Path, SlgKvkPhaseRequest, SlgKvkPhaseResponse> {
    private val slgInsightService: SlgInsightService
        get() = SingletonFactory.getInst(SlgInsightService::class.java)

    @Serializable
    @Resource("/api/slg/kvk/phase")
    class Path

    /*
     功能：处理更新 SLG 跨服 KvK 赛季阶段的 HTTP 请求并返回变更结果。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, slgKvkPhaseRequest: SlgKvkPhaseRequest): SlgKvkPhaseResponse {
        return slgInsightService.updateKvkPhase(slgKvkPhaseRequest)
    }
}
