package game.portal.modules.game.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.portal.modules.game.GameRouteService
import game.portal.modules.game.model.GameAddressResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：检查集群就绪状态，轮询选出供客户端直连的 Game 地址。
 */
@HttpEndpoint(HttpVerb.GET)
object GameAddressController : IResourceHandler<GameAddressController.Path, Unit, GameAddressResponse> {
    private val gameRouteService: GameRouteService
        get() = SingletonFactory.getInst(GameRouteService::class.java)

    @Serializable
    @Resource("/game")
    class Path

    /*
     功能：处理获取可用 Game 服连接地址的 HTTP 请求。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, requestBody: Unit): GameAddressResponse {
        return gameRouteService.selectGameAddress()
    }
}
