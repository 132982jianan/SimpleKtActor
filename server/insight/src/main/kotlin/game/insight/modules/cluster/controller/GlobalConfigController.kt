package game.insight.modules.cluster.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.insight.modules.cluster.InsightClusterService
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/*
 功能：返回当前节点生效的全局配置。
 */
@HttpEndpoint(HttpVerb.GET)
object GlobalConfigController : IResourceHandler<GlobalConfigController.Path, Unit, JsonObject> {
    private val insightClusterService: InsightClusterService
        get() = SingletonFactory.getInst(InsightClusterService::class.java)

    @Serializable
    @Resource("/api/config/global")
    class Path

    /*
     功能：处理获取全局配置的 HTTP 请求并返回配置 JSON。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, requestBody: Unit): JsonObject {
        return insightClusterService.getGlobalConfig()
    }
}
