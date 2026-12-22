package game.common.http

import game.common.service.IService
import io.ktor.server.routing.RoutingContext

/** Controller 声明资源、请求体、响应体，由注册器统一收发。 */
interface IResourceHandler<Path : Any, Req : Any, Rep : Any> : IService {
    suspend fun handlerCall(routingContext: RoutingContext, path: Path, requestBody: Req): Rep
}
