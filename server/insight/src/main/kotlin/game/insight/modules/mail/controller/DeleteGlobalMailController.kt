package game.insight.modules.mail.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.insight.modules.mail.InsightMailService
import game.insight.modules.mail.model.SendMailResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：撤回指定 ID 全服邮件模板 HTTP 接口。
 */
@HttpEndpoint(HttpVerb.DELETE)
object DeleteGlobalMailController : IResourceHandler<DeleteGlobalMailController.Path, Unit, SendMailResponse> {
    private val insightMailService: InsightMailService
        get() = SingletonFactory.getInst(InsightMailService::class.java)

    @Serializable
    @Resource("/api/mail/global/{globalMailId}")
    data class Path(
        val globalMailId: Long,
    )

    /*
     功能：处理撤回指定全服邮件模板的 HTTP 请求并返回操作结果。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, requestBody: Unit): SendMailResponse {
        return insightMailService.deleteGlobalMail(path.globalMailId)
    }
}
