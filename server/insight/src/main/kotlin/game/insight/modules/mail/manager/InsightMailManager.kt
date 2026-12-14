package game.insight.modules.mail.manager

import game.common.rpc.Cluster
import game.common.service.IService
import game.insight.modules.mail.model.GlobalMailListResponse
import game.insight.modules.mail.model.GlobalMailViewResponse
import game.insight.modules.mail.model.MailRewardPayload
import game.insight.modules.mail.model.SendGlobalMailRequest
import game.insight.modules.mail.model.SendMailResponse
import game.insight.modules.mail.model.SendPlayerMailRequest
import game.proto.MailRewardItem
import game.rpc.proto.CenterMailDeleteGlobalAsk
import game.rpc.proto.CenterMailListGlobalAsk
import game.rpc.proto.CenterMailSendGlobalAsk
import game.rpc.proto.CenterMailSendPlayerAsk

/*
 功能：Insight 运维邮件业务管理器，将 HTTP 运维指令经 gRPC 转发至 Center.MailManagerActor。
 */
object InsightMailManager : IService {
    /*
     功能：向指定玩家 ID 列表定向投递运维邮件。
     */
    suspend fun sendPlayerMail(req: SendPlayerMailRequest): SendMailResponse {
        val askBuilder = CenterMailSendPlayerAsk.newBuilder()
            .addAllTargetPlayerIds(req.targetPlayerIds)
            .setTemplateKey(req.templateKey)
            .setTitle(req.title)
            .setContent(req.content)
            .setExpireDays(req.expireDays)
            .setShowOnly(req.showOnly)
        for (reward in req.rewards) {
            askBuilder.addRewards(
                MailRewardItem.newBuilder()
                    .setItemId(reward.itemId)
                    .setCount(reward.count)
                    .build(),
            )
        }
        val answer = Cluster.callCenter { stub ->
            stub.mailSendPlayer(askBuilder.build())
        } ?: return SendMailResponse(ok = false, message = "Center 节点不可用")
        return SendMailResponse(
            ok = answer.ok,
            message = answer.message,
            sentCount = answer.sentCount,
        )
    }

    /*
     功能：发布全服邮件模板至 Center.MailManagerActor。
     */
    suspend fun sendGlobalMail(req: SendGlobalMailRequest): SendMailResponse {
        val askBuilder = CenterMailSendGlobalAsk.newBuilder()
            .setTitle(req.title)
            .setContent(req.content)
            .setExpireDays(req.expireDays)
            .setMinPlayerCreatedAtMs(req.minPlayerCreatedAtMs)
            .setMaxPlayerCreatedAtMs(req.maxPlayerCreatedAtMs)
            .setOperator(req.operator)
        for (reward in req.rewards) {
            askBuilder.addRewards(
                MailRewardItem.newBuilder()
                    .setItemId(reward.itemId)
                    .setCount(reward.count)
                    .build(),
            )
        }
        val answer = Cluster.callCenter { stub ->
            stub.mailSendGlobal(askBuilder.build())
        } ?: return SendMailResponse(ok = false, message = "Center 节点不可用")
        return SendMailResponse(
            ok = answer.ok,
            message = answer.message,
            globalMailId = answer.globalMailId,
        )
    }

    /*
     功能：查询当前所有未过期的全服邮件模板列表。
     */
    suspend fun listGlobalMails(): GlobalMailListResponse {
        val answer = Cluster.callCenter { stub ->
            stub.mailListGlobal(CenterMailListGlobalAsk.getDefaultInstance())
        } ?: return GlobalMailListResponse(mails = emptyList())
        val viewList = answer.mailsList.map { view ->
            GlobalMailViewResponse(
                globalMailId = view.globalMailId,
                title = view.title,
                content = view.content,
                rewards = view.rewardsList.map { item -> MailRewardPayload(item.itemId, item.count) },
                createdAtMs = view.createdAtMs,
                expireAtMs = view.expireAtMs,
                operator = view.operator,
            )
        }
        return GlobalMailListResponse(mails = viewList)
    }

    /*
     功能：撤回指定 ID 的全服邮件模板。
     */
    suspend fun deleteGlobalMail(globalMailId: Long): SendMailResponse {
        val answer = Cluster.callCenter { stub ->
            stub.mailDeleteGlobal(
                CenterMailDeleteGlobalAsk.newBuilder()
                    .setGlobalMailId(globalMailId)
                    .build(),
            )
        } ?: return SendMailResponse(ok = false, message = "Center 节点不可用")
        return SendMailResponse(
            ok = answer.ok,
            message = answer.message,
            globalMailId = globalMailId,
        )
    }
}
