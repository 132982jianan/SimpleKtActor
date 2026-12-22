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
        // 1. 组装定向邮件请求与附件奖励列表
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
        // 2. 通过 Center RPC 执行邮件投递
        val answer = Cluster.callCenter { stub ->
            stub.mailSendPlayer(askBuilder.build())
        } ?: return SendMailResponse(ok = false, message = "Center 节点不可用")
        // 3. 封装发送结果与实际投递数量返回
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
        // 1. 组装全服邮件模板请求与附件奖励列表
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
        // 2. 调用 Center RPC 发布全服邮件模板
        val answer = Cluster.callCenter { stub ->
            stub.mailSendGlobal(askBuilder.build())
        } ?: return SendMailResponse(ok = false, message = "Center 节点不可用")
        // 3. 封装发布结果与全服邮件 ID 返回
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
        // 1. 从 Center 查询全部有效全服邮件模板
        val answer = Cluster.callCenter { stub ->
            stub.mailListGlobal(CenterMailListGlobalAsk.getDefaultInstance())
        } ?: return GlobalMailListResponse(mails = emptyList())
        // 2. 将 Protobuf 邮件列表转换为 HTTP 响应视图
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
        // 1. 调用 Center RPC 撤回目标全服邮件模板
        val answer = Cluster.callCenter { stub ->
            stub.mailDeleteGlobal(
                CenterMailDeleteGlobalAsk.newBuilder()
                    .setGlobalMailId(globalMailId)
                    .build(),
            )
        } ?: return SendMailResponse(ok = false, message = "Center 节点不可用")
        // 2. 返回撤回操作结果
        return SendMailResponse(
            ok = answer.ok,
            message = answer.message,
            globalMailId = globalMailId,
        )
    }
}
