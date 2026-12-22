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
    suspend fun sendPlayerMail(sendPlayerMailRequest: SendPlayerMailRequest): SendMailResponse {
        // 1. 组装定向邮件请求与附件奖励列表
        val centerMailSendPlayerAskBuilder = CenterMailSendPlayerAsk.newBuilder()
            .addAllTargetPlayerIds(sendPlayerMailRequest.targetPlayerIds)
            .setTemplateKey(sendPlayerMailRequest.templateKey)
            .setTitle(sendPlayerMailRequest.title)
            .setContent(sendPlayerMailRequest.content)
            .setExpireDays(sendPlayerMailRequest.expireDays)
            .setShowOnly(sendPlayerMailRequest.showOnly)
        for (rewardPayload in sendPlayerMailRequest.rewards) {
            centerMailSendPlayerAskBuilder.addRewards(
                MailRewardItem.newBuilder()
                    .setItemId(rewardPayload.itemId)
                    .setCount(rewardPayload.count)
                    .build(),
            )
        }
        // 2. 通过 Center RPC 执行邮件投递
        val centerMailSendPlayerAnswer = Cluster.callCenter { stub ->
            stub.mailSendPlayer(centerMailSendPlayerAskBuilder.build())
        } ?: return SendMailResponse(ok = false, message = "Center 节点不可用")
        // 3. 封装发送结果与实际投递数量返回
        return SendMailResponse(
            ok = centerMailSendPlayerAnswer.ok,
            message = centerMailSendPlayerAnswer.message,
            sentCount = centerMailSendPlayerAnswer.sentCount,
        )
    }

    /*
     功能：发布全服邮件模板至 Center.MailManagerActor。
     */
    suspend fun sendGlobalMail(sendGlobalMailRequest: SendGlobalMailRequest): SendMailResponse {
        // 1. 组装全服邮件模板请求与附件奖励列表
        val centerMailSendGlobalAskBuilder = CenterMailSendGlobalAsk.newBuilder()
            .setTitle(sendGlobalMailRequest.title)
            .setContent(sendGlobalMailRequest.content)
            .setExpireDays(sendGlobalMailRequest.expireDays)
            .setMinPlayerCreatedAtMs(sendGlobalMailRequest.minPlayerCreatedAtMs)
            .setMaxPlayerCreatedAtMs(sendGlobalMailRequest.maxPlayerCreatedAtMs)
            .setOperator(sendGlobalMailRequest.operator)
        for (rewardPayload in sendGlobalMailRequest.rewards) {
            centerMailSendGlobalAskBuilder.addRewards(
                MailRewardItem.newBuilder()
                    .setItemId(rewardPayload.itemId)
                    .setCount(rewardPayload.count)
                    .build(),
            )
        }
        // 2. 调用 Center RPC 发布全服邮件模板
        val centerMailSendGlobalAnswer = Cluster.callCenter { stub ->
            stub.mailSendGlobal(centerMailSendGlobalAskBuilder.build())
        } ?: return SendMailResponse(ok = false, message = "Center 节点不可用")
        // 3. 封装发布结果与全服邮件 ID 返回
        return SendMailResponse(
            ok = centerMailSendGlobalAnswer.ok,
            message = centerMailSendGlobalAnswer.message,
            globalMailId = centerMailSendGlobalAnswer.globalMailId,
        )
    }

    /*
     功能：查询当前所有未过期的全服邮件模板列表。
     */
    suspend fun listGlobalMails(): GlobalMailListResponse {
        // 1. 从 Center 查询全部有效全服邮件模板
        val centerMailListGlobalAnswer = Cluster.callCenter { stub ->
            stub.mailListGlobal(CenterMailListGlobalAsk.getDefaultInstance())
        } ?: return GlobalMailListResponse(mails = emptyList())
        // 2. 将 Protobuf 邮件列表转换为 HTTP 响应视图
        val viewList = centerMailListGlobalAnswer.mailsList.map { mailView ->
            GlobalMailViewResponse(
                globalMailId = mailView.globalMailId,
                title = mailView.title,
                content = mailView.content,
                rewards = mailView.rewardsList.map { rewardItem -> MailRewardPayload(rewardItem.itemId, rewardItem.count) },
                createdAtMs = mailView.createdAtMs,
                expireAtMs = mailView.expireAtMs,
                operator = mailView.operator,
            )
        }
        return GlobalMailListResponse(mails = viewList)
    }

    /*
     功能：撤回指定 ID 的全服邮件模板。
     */
    suspend fun deleteGlobalMail(globalMailId: Long): SendMailResponse {
        // 1. 调用 Center RPC 撤回目标全服邮件模板
        val centerMailDeleteGlobalAnswer = Cluster.callCenter { stub ->
            stub.mailDeleteGlobal(
                CenterMailDeleteGlobalAsk.newBuilder()
                    .setGlobalMailId(globalMailId)
                    .build(),
            )
        } ?: return SendMailResponse(ok = false, message = "Center 节点不可用")
        // 2. 返回撤回操作结果
        return SendMailResponse(
            ok = centerMailDeleteGlobalAnswer.ok,
            message = centerMailDeleteGlobalAnswer.message,
            globalMailId = globalMailId,
        )
    }
}
