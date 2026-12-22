package game.center.modules.mail.manager

import game.common.db.DbGlobalMail
import game.common.db.DbMail
import game.common.service.IService
import game.proto.MailInfo
import game.proto.MailSummaryPush
import game.rpc.proto.CenterMailGlobalView

/*
 功能：邮件领域 Protobuf 协议组装管理器（WBS 风格），将持久化邮件文档转换为客户端及运维视图协议。
 */
object MailProtoManager : IService {
    /*
     功能：将单封持久化个人邮件转换为客户端 MailInfo 协议。
     */
    fun toMailInfo(dbMail: DbMail): MailInfo {
        // 1. 填充邮件基础元数据与状态标志位
        val builder = MailInfo.newBuilder()
            .setMailId(dbMail._id)
            .setTemplateKey(dbMail.templateKey)
            .setTitle(dbMail.title)
            .setContent(dbMail.content)
            .setCreatedAtMs(dbMail.createdAt.toEpochMilliseconds())
            .setExpireAtMs(dbMail.expireAt.toEpochMilliseconds())
            .setFlag(dbMail.flag)
            .setGlobalMailId(dbMail.globalMailId)
            .setMailCategory(dbMail.mailCategory)
            .setExtraJson(dbMail.extraJson)
        // 2. 追加全部附件奖励项并构建协议对象
        for (rewardEntry in dbMail.rewards) {
            builder.addRewards(rewardEntry.toProto())
        }
        return builder.build()
    }

    /*
     功能：根据个人有效邮件集合计算红点摘要 MailSummaryPush（总数/未读数/可领附件数）。
     */
    fun toMailSummaryPush(validMailList: Collection<DbMail>): MailSummaryPush {
        // 1. 遍历有效邮件列表累加未读数与可领附件数
        var unreadCount = 0
        var unclaimedCount = 0
        for (mailDoc in validMailList) {
            if (!mailDoc.isRead) {
                unreadCount++
            }
            if (mailDoc.hasClaimableReward) {
                unclaimedCount++
            }
        }
        // 2. 组装邮箱红点摘要推送协议
        return MailSummaryPush.newBuilder()
            .setTotalCount(validMailList.size)
            .setUnreadCount(unreadCount)
            .setUnclaimedCount(unclaimedCount)
            .build()
    }

    /*
     功能：将全服邮件模板文档转换为运维后台查询视图 CenterMailGlobalView。
     */
    fun toGlobalMailView(dbGlobalMail: DbGlobalMail): CenterMailGlobalView {
        val builder = CenterMailGlobalView.newBuilder()
            .setGlobalMailId(dbGlobalMail._id)
            .setTitle(dbGlobalMail.title)
            .setContent(dbGlobalMail.content)
            .setCreatedAtMs(dbGlobalMail.createdAt.toEpochMilliseconds())
            .setExpireAtMs(dbGlobalMail.expireAt.toEpochMilliseconds())
            .setOperator(dbGlobalMail.operator)
        for (rewardEntry in dbGlobalMail.rewards) {
            builder.addRewards(rewardEntry.toProto())
        }
        return builder.build()
    }
}
