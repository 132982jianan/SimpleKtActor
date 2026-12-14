package game.insight.modules.mail.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.insight.modules.mail.InsightMailService
import game.insight.modules.mail.model.SendMailResponse
import game.insight.modules.mail.model.SendPlayerMailRequest
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：定向向单人或多人发送运维邮件 HTTP 接口。
 */
@HttpEndpoint(HttpVerb.POST)
object SendPlayerMailController : IResourceHandler<SendPlayerMailController.Path, SendPlayerMailRequest, SendMailResponse> {
    private val insightMailService: InsightMailService
        get() = SingletonFactory.getInst(InsightMailService::class.java)

    @Serializable
    @Resource("/api/mail/send-player")
    class Path

    override suspend fun handlerCall(ctx: RoutingContext, path: Path, req: SendPlayerMailRequest): SendMailResponse {
        return insightMailService.sendPlayerMail(req)
    }
}
