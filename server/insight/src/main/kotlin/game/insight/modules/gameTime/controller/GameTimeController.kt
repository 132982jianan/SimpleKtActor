package game.insight.modules.gameTime.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.insight.modules.gameTime.InsightTimeService
import game.insight.modules.gameTime.model.GameTimeResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：返回当前逻辑时间和时间偏移。
 */
@HttpEndpoint(HttpVerb.GET)
object GameTimeController : IResourceHandler<GameTimeController.Path, Unit, GameTimeResponse> {
    private val insightTimeService: InsightTimeService
        get() = SingletonFactory.getInst(InsightTimeService::class.java)

    @Serializable
    @Resource("/api/game-time")
    class Path

    /*
     功能：处理查询当前逻辑时间的 HTTP 请求并返回时间与偏移信息。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, requestBody: Unit): GameTimeResponse {
        return insightTimeService.getGameTime()
    }
}
