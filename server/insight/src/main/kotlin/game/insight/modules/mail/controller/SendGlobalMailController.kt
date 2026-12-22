package game.insight.modules.mail.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.insight.modules.mail.InsightMailService
import game.insight.modules.mail.model.SendGlobalMailRequest
import game.insight.modules.mail.model.SendMailResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：发布全服邮件模板 HTTP 接口。
 */
@HttpEndpoint(HttpVerb.POST)
object SendGlobalMailController : IResourceHandler<SendGlobalMailController.Path, SendGlobalMailRequest, SendMailResponse> {
    private val insightMailService: InsightMailService
        get() = SingletonFactory.getInst(InsightMailService::class.java)

    @Serializable
    @Resource("/api/mail/send-global")
    class Path

    /*
     功能：处理发布全服邮件模板的 HTTP 请求并返回发送结果。
     */
    override suspend fun handlerCall(routingContext: RoutingContext, path: Path, sendGlobalMailRequest: SendGlobalMailRequest): SendMailResponse {
        return insightMailService.sendGlobalMail(sendGlobalMailRequest)
    }
}
