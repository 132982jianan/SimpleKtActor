package game.insight.modules.gameTime.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.modules.gameTime.model.UpdateGameTimeResponse
import game.common.service.SingletonFactory
import game.insight.modules.gameTime.InsightTimeService
import game.insight.modules.gameTime.model.UpdateGameTimeRequest
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：处理逻辑时间调整并返回同步结果。
 */
@HttpEndpoint(HttpVerb.POST)
object UpdateGameTimeController : IResourceHandler<UpdateGameTimeController.Path, UpdateGameTimeRequest, UpdateGameTimeResponse> {
    private val insightTimeService: InsightTimeService
        get() = SingletonFactory.getInst(InsightTimeService::class.java)

    @Serializable
    @Resource("/api/game-time/update")
    class Path

    /*
     功能：处理调整集群逻辑时间的 HTTP 请求并返回全服同步结果。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, updateGameTimeRequest: UpdateGameTimeRequest): UpdateGameTimeResponse {
        return insightTimeService.updateGameTime(updateGameTimeRequest)
    }
}
