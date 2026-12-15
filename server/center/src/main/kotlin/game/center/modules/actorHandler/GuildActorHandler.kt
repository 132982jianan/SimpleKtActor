package game.center.modules.actorHandler

import game.center.modules.guild.actor.GuildActor
import game.center.modules.guild.actor.GuildManagerActor
import game.common.actor.Actor
import game.center.modules.guild.GuildService
import game.center.modules.guild.actor.GuildActorId
import game.center.modules.guild.actor.GuildActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.ActorAnswer
import game.rpc.proto.CenterGuildApplyAnswer
import game.rpc.proto.CenterGuildApplyAsk
import game.rpc.proto.CenterGuildChatHistoryAnswer
import game.rpc.proto.CenterGuildChatHistoryAsk
import game.rpc.proto.CenterGuildChatSendAnswer
import game.rpc.proto.CenterGuildChatSendAsk
import game.rpc.proto.CenterGuildDisbandAnswer
import game.rpc.proto.CenterGuildDisbandAsk
import game.rpc.proto.CenterGuildHandleApplyAnswer
import game.rpc.proto.CenterGuildHandleApplyAsk
import game.rpc.proto.CenterGuildInfoAnswer
import game.rpc.proto.CenterGuildInfoAsk
import game.rpc.proto.CenterGuildKickAnswer
import game.rpc.proto.CenterGuildKickAsk
import game.rpc.proto.CenterGuildLeaveAnswer
import game.rpc.proto.CenterGuildLeaveAsk
import game.rpc.proto.CenterGuildSetRoleAnswer
import game.rpc.proto.CenterGuildSetRoleAsk
import game.rpc.proto.CenterGuildTransferAnswer
import game.rpc.proto.CenterGuildTransferAsk
import game.rpc.proto.CenterGuildUpdateNoticeAnswer
import game.rpc.proto.CenterGuildUpdateNoticeAsk
import game.rpc.proto.CenterGuildUpdateSettingAnswer
import game.rpc.proto.CenterGuildUpdateSettingAsk
import game.rpc.proto.CenterSlgGuildHelpOpAnswer
import game.rpc.proto.CenterSlgGuildHelpOpAsk
import game.rpc.proto.CenterSlgGuildTechDonateAnswer
import game.rpc.proto.CenterSlgGuildTechDonateAsk
import game.rpc.proto.GuildClearApplyAnswer
import game.rpc.proto.GuildClearApplyAsk
import game.rpc.proto.GuildInitAsk

/*
 功能：GuildActor 的消息注册入口。
 */
class GuildActorHandler : IActorHandler {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<GuildActorId, GuildActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.GuildActor）读取公会聊天历史。
            protoRequest<CenterGuildChatHistoryAsk, CenterGuildChatHistoryAnswer> { actor ->
                val response = guildService.handleGuildChatHistory(actor.state)
                CenterGuildChatHistoryAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）发送公会聊天消息。
            protoRequest<CenterGuildChatSendAsk, CenterGuildChatSendAnswer> { actor ->
                val response = guildService.handleGuildChatSend(actor.state, playerId, request)
                CenterGuildChatSendAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）申请加入公会。
            protoRequest<CenterGuildApplyAsk, CenterGuildApplyAnswer> { actor ->
                val response = guildService.handleGuildApply(actor.state, playerId)
                CenterGuildApplyAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）解散公会。
            protoRequest<CenterGuildDisbandAsk, CenterGuildDisbandAnswer> { actor ->
                val response = guildService.handleGuildDisband(actor, playerId)
                CenterGuildDisbandAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）审批入会申请。
            protoRequest<CenterGuildHandleApplyAsk, CenterGuildHandleApplyAnswer> { actor ->
                val response = guildService.handleGuildApplyApproval(actor.state, playerId, request)
                CenterGuildHandleApplyAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）查询我的公会详情。
            protoRequest<CenterGuildInfoAsk, CenterGuildInfoAnswer> { actor ->
                val response = guildService.handleGuildInfo(actor.state)
                CenterGuildInfoAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）踢出公会成员。
            protoRequest<CenterGuildKickAsk, CenterGuildKickAnswer> { actor ->
                val response = guildService.handleGuildKick(actor.state, playerId, request)
                CenterGuildKickAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）主动退出公会。
            protoRequest<CenterGuildLeaveAsk, CenterGuildLeaveAnswer> { actor ->
                val response = guildService.handleGuildLeave(actor.state, playerId)
                CenterGuildLeaveAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）设置成员职级。
            protoRequest<CenterGuildSetRoleAsk, CenterGuildSetRoleAnswer> { actor ->
                val response = guildService.handleGuildSetRole(actor.state, playerId, request)
                CenterGuildSetRoleAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）转让会长。
            protoRequest<CenterGuildTransferAsk, CenterGuildTransferAnswer> { actor ->
                val response = guildService.handleGuildTransfer(actor.state, playerId, request)
                CenterGuildTransferAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）修改公会公告。
            protoRequest<CenterGuildUpdateNoticeAsk, CenterGuildUpdateNoticeAnswer> { actor ->
                val response = guildService.handleGuildUpdateNotice(actor.state, playerId, request)
                CenterGuildUpdateNoticeAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）修改公会设置。
            protoRequest<CenterGuildUpdateSettingAsk, CenterGuildUpdateSettingAnswer> { actor ->
                val response = guildService.handleGuildUpdateSetting(actor.state, playerId, request)
                CenterGuildUpdateSettingAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）SLG 联盟帮助队列列表、发起求助或一键帮助盟友。
            protoRequest<CenterSlgGuildHelpOpAsk, CenterSlgGuildHelpOpAnswer> { actor ->
                guildService.handleSlgGuildHelpOp(actor.state, this)
            }

            //功能：（Game.PlayerActor -> Center.GuildActor）SLG 联盟科技资源捐献。
            protoRequest<CenterSlgGuildTechDonateAsk, CenterSlgGuildTechDonateAnswer> { actor ->
                guildService.handleSlgGuildTechDonate(actor.state, this)
            }

            /*******************非玩家请求*******************/

            //功能：（Center.GuildManagerActor -> Center.GuildActor）从 MongoDB 读取本公会并创建 Actor 状态；找不到文档时关闭 Actor。
            protoSpawn<GuildInitAsk, ActorAnswer> { actor ->
                guildService.handleGuildInit(actor, this)
            }

            //功能：（Center.GuildManagerActor -> Center.GuildActor）从本公会的待审批列表移除指定玩家，并保存变更。
            protoRequest<GuildClearApplyAsk, GuildClearApplyAnswer> { actor ->
                guildService.handleGuildClearPendingApply(actor, this)
            }
        }
    }
}
