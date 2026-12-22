package game.insight.modules.mail

import game.common.service.IService
import game.common.service.SingletonFactory
import game.insight.modules.mail.manager.InsightMailManager
import game.insight.modules.mail.model.GlobalMailListResponse
import game.insight.modules.mail.model.SendGlobalMailRequest
import game.insight.modules.mail.model.SendMailResponse
import game.insight.modules.mail.model.SendPlayerMailRequest

/*
 功能：Insight 运维邮件领域唯一对外入口，供 4 个 HTTP Controller 调用。
 */
object InsightMailService : IService {
    private val insightMailManager: InsightMailManager
        get() = SingletonFactory.getInst(InsightMailManager::class.java)

    /*
     功能：定向向指定玩家列表发送运维邮件。
     */
    suspend fun sendPlayerMail(sendPlayerMailRequest: SendPlayerMailRequest): SendMailResponse {
        return insightMailManager.sendPlayerMail(sendPlayerMailRequest)
    }

    /*
     功能：发布全服邮件模板。
     */
    suspend fun sendGlobalMail(sendGlobalMailRequest: SendGlobalMailRequest): SendMailResponse {
        return insightMailManager.sendGlobalMail(sendGlobalMailRequest)
    }

    /*
     功能：查询有效全服邮件模板列表。
     */
    suspend fun listGlobalMails(): GlobalMailListResponse {
        return insightMailManager.listGlobalMails()
    }

    /*
     功能：撤回指定全服邮件模板。
     */
    suspend fun deleteGlobalMail(globalMailId: Long): SendMailResponse {
        return insightMailManager.deleteGlobalMail(globalMailId)
    }
}
