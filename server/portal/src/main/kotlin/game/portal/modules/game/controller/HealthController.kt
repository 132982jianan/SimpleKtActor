package game.portal.modules.game.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.portal.modules.game.GameRouteService
import game.portal.modules.game.model.HealthResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：返回 Portal 健康状态。
 */
@HttpEndpoint(HttpVerb.GET)
object HealthController : IResourceHandler<HealthController.Path, Unit, HealthResponse> {
    private val gameRouteService: GameRouteService
        get() = SingletonFactory.getInst(GameRouteService::class.java)

    @Serializable
    @Resource("/health")
    class Path

    /*
     功能：处理 Portal 健康检查的 HTTP 请求并返回服务状态。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, requestBody: Unit): HealthResponse {
        return gameRouteService.getHealthStatus()
    }
}
