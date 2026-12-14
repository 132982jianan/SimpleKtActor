package game.insight.modules.mail.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.insight.modules.mail.InsightMailService
import game.insight.modules.mail.model.GlobalMailListResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：查询当前有效全服邮件模板列表 HTTP 接口。
 */
@HttpEndpoint(HttpVerb.GET)
object ListGlobalMailsController : IResourceHandler<ListGlobalMailsController.Path, Unit, GlobalMailListResponse> {
    private val insightMailService: InsightMailService
        get() = SingletonFactory.getInst(InsightMailService::class.java)

    @Serializable
    @Resource("/api/mail/global")
    class Path

    override suspend fun handlerCall(ctx: RoutingContext, path: Path, req: Unit): GlobalMailListResponse {
        return insightMailService.listGlobalMails()
    }
}
