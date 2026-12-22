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

    /*
     功能：处理查询有效全服邮件模板列表的 HTTP 请求并返回邮件数据。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, requestBody: Unit): GlobalMailListResponse {
        return insightMailService.listGlobalMails()
    }
}
