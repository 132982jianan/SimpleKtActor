package game.center.modules.guild

import game.center.modules.guild.actor.GuildActor
import game.center.modules.guild.actor.GuildManagerActor
import game.center.modules.guild.manager.GuildActorManager
import game.center.modules.guild.manager.GuildIndexManager
import game.center.modules.guild.actor.GuildActorId
import game.center.modules.guild.actor.GuildActorState
import game.center.modules.guild.actor.GuildManagerActorId
import game.center.modules.guild.actor.GuildManagerActorState
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GuildApplyResp
import game.proto.GuildCreateReq
import game.proto.GuildCreateResp
import game.proto.GuildDisbandResp
import game.proto.GuildHandleApplyReq
import game.proto.GuildHandleApplyResp
import game.proto.GuildInfoResp
import game.proto.GuildKickReq
import game.proto.GuildKickResp
import game.proto.GuildLeaveResp
import game.proto.GuildListReq
import game.proto.GuildListResp
import game.proto.GuildSetRoleReq
import game.proto.GuildSetRoleResp
import game.proto.GuildTransferReq
import game.proto.GuildTransferResp
import game.proto.GuildUpdateNoticeReq
import game.proto.GuildUpdateNoticeResp
import game.proto.GuildUpdateSettingReq
import game.proto.GuildUpdateSettingResp
import game.rpc.proto.GuildInitAnswer
import game.rpc.proto.GuildManagerInitAnswer
import game.rpc.proto.CenterGuildApplyAnswer
import game.rpc.proto.CenterGuildApplyAsk
import game.rpc.proto.CenterGuildChatHistoryAnswer
import game.rpc.proto.CenterGuildChatHistoryAsk
import game.rpc.proto.CenterGuildChatSendAnswer
import game.rpc.proto.CenterGuildChatSendAsk
import game.rpc.proto.CenterGuildCreateAnswer
import game.rpc.proto.CenterGuildCreateAsk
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
import game.rpc.proto.CenterGuildListAnswer
import game.rpc.proto.CenterGuildListAsk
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
import game.rpc.proto.GuildCommitJoinAnswer
import game.rpc.proto.GuildCommitJoinAsk
import game.rpc.proto.GuildInitAsk
import game.rpc.proto.GuildManagerSyncAnswer
import game.rpc.proto.GuildManagerSyncAsk
import game.rpc.proto.GuildPlayerLookupAnswer
import game.rpc.proto.GuildPlayerLookupAsk
import game.rpc.proto.GuildRecordApplyAnswer
import game.rpc.proto.GuildRecordApplyAsk

/*
 功能：Center 公会领域的唯一对外服务入口（全 Protobuf 通信）。
 */
object GuildService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    // 单个公会 Actor 管理器
    private val guildActorManager: GuildActorManager
        get() = SingletonFactory.getInst(GuildActorManager::class.java)

    // 全局公会索引与裁决 Actor 管理器
    private val guildIndexManager: GuildIndexManager
        get() = SingletonFactory.getInst(GuildIndexManager::class.java)

    /*
     功能：从 MongoDB 初始化全局公会索引并拉起全部公会 Actor。
     */
    suspend fun callGuildManagerActorInitFromDatabase() {
        guildIndexManager.callGuildManagerActorInitFromDatabase()
    }

    /*
     功能：查询玩家当前所属公会归属。
     */
    suspend fun callGuildManagerActorLookupPlayerGuild(playerId: Long): GuildPlayerLookupAnswer {
        return guildIndexManager.callGuildManagerActorLookupPlayerGuild(playerId)
    }

    /*
     功能：返回当前公会的最近聊天记录。
     */
    fun handleGuildChatHistory(actor: GuildActor): CenterGuildChatHistoryAnswer {
        val response = guildActorManager.handleGuildChatHistory(actor.state)
        return CenterGuildChatHistoryAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：校验公会聊天内容，保存记录并推送给公会成员。
     */
    suspend fun handleGuildChatSend(
        actor: GuildActor,
        ask: CenterGuildChatSendAsk,
    ): CenterGuildChatSendAnswer {
        val response = guildActorManager.handleGuildChatSend(actor.state, ask.playerId, ask.request)
        return CenterGuildChatSendAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：校验申请人和公会容量，按入会设置直接接纳或记录申请。
     */
    suspend fun handleGuildApply(actor: GuildActor, ask: CenterGuildApplyAsk): CenterGuildApplyAnswer {
        val response = guildActorManager.handleGuildApply(actor.state, ask.playerId)
        return CenterGuildApplyAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：校验会名和玩家归属，建立公会并将创建者登记为会长。
     */
    suspend fun handleGuildCreate(
        actor: GuildManagerActor,
        ask: CenterGuildCreateAsk,
    ): CenterGuildCreateAnswer {
        val response = guildIndexManager.handleGuildCreate(actor, ask.playerId, ask.request)
        return CenterGuildCreateAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：校验会长权限，解散公会并同步成员归属。
     */
    suspend fun handleGuildDisband(
        actor: GuildActor,
        ask: CenterGuildDisbandAsk,
    ): CenterGuildDisbandAnswer {
        val response = guildActorManager.handleGuildDisband(actor, ask.playerId)
        return CenterGuildDisbandAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：校验管理权限并处理入会申请，通过时提交全局入会裁决。
     */
    suspend fun handleGuildApplyApproval(
        actor: GuildActor,
        ask: CenterGuildHandleApplyAsk,
    ): CenterGuildHandleApplyAnswer {
        val response = guildActorManager.handleGuildApplyApproval(actor.state, ask.playerId, ask.request)
        return CenterGuildHandleApplyAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：返回当前公会的成员、申请等详情。
     */
    suspend fun handleGuildInfo(actor: GuildActor): CenterGuildInfoAnswer {
        val response = guildActorManager.handleGuildInfo(actor.state)
        return CenterGuildInfoAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：校验操作者权限，移除目标成员并同步其公会归属。
     */
    suspend fun handleGuildKick(
        actor: GuildActor,
        ask: CenterGuildKickAsk,
    ): CenterGuildKickAnswer {
        val response = guildActorManager.handleGuildKick(actor.state, ask.playerId, ask.request)
        return CenterGuildKickAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：处理成员主动退会并更新公会归属。
     */
    suspend fun handleGuildLeave(actor: GuildActor, ask: CenterGuildLeaveAsk): CenterGuildLeaveAnswer {
        val response = guildActorManager.handleGuildLeave(actor.state, ask.playerId)
        return CenterGuildLeaveAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：根据筛选条件查询同区服公会索引，返回本服公会列表。
     */
    suspend fun handleGuildList(
        actor: GuildManagerActor,
        ask: CenterGuildListAsk,
    ): CenterGuildListAnswer {
        val response = guildIndexManager.handleGuildList(actor, ask.playerId, ask.request)
        return CenterGuildListAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：校验操作者权限并更新成员职级。
     */
    suspend fun handleGuildSetRole(
        actor: GuildActor,
        ask: CenterGuildSetRoleAsk,
    ): CenterGuildSetRoleAnswer {
        val response = guildActorManager.handleGuildSetRole(actor.state, ask.playerId, ask.request)
        return CenterGuildSetRoleAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：将会长职级转交给指定成员并刷新公会资料。
     */
    suspend fun handleGuildTransfer(
        actor: GuildActor,
        ask: CenterGuildTransferAsk,
    ): CenterGuildTransferAnswer {
        val response = guildActorManager.handleGuildTransfer(actor.state, ask.playerId, ask.request)
        return CenterGuildTransferAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：校验管理权限并更新公会公告。
     */
    suspend fun handleGuildUpdateNotice(
        actor: GuildActor,
        ask: CenterGuildUpdateNoticeAsk,
    ): CenterGuildUpdateNoticeAnswer {
        val response = guildActorManager.handleGuildUpdateNotice(actor.state, ask.playerId, ask.request)
        return CenterGuildUpdateNoticeAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：校验管理权限并更新公会入会设置。
     */
    suspend fun handleGuildUpdateSetting(
        actor: GuildActor,
        ask: CenterGuildUpdateSettingAsk,
    ): CenterGuildUpdateSettingAnswer {
        val response = guildActorManager.handleGuildUpdateSetting(actor.state, ask.playerId, ask.request)
        return CenterGuildUpdateSettingAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：移除已经失效的入会申请。
     */
    suspend fun handleGuildClearPendingApply(
        actor: GuildActor,
        request: GuildClearApplyAsk,
    ): GuildClearApplyAnswer {
        return guildActorManager.handleGuildClearPendingApply(actor, request)
    }

    /*
     功能：从 MongoDB 加载目标公会文档并初始化公会 Actor。
     */
    suspend fun handleGuildInit(
        actor: GuildActor,
        request: GuildInitAsk,
    ): GuildInitAnswer {
        return guildActorManager.handleGuildInit(actor, request)
    }

    /*
     功能：通过全局公会索引串行确认玩家归属，防止重复入会。
     */
    suspend fun handleGuildManagerCommitJoin(
        actor: GuildManagerActor,
        request: GuildCommitJoinAsk,
    ): GuildCommitJoinAnswer {
        return guildIndexManager.handleGuildManagerCommitJoin(actor, request)
    }

    /*
     功能：从数据库重建公会与成员的全局索引。
     */
    suspend fun handleGuildManagerInitIndex(
        actor: GuildManagerActor,
    ): GuildManagerInitAnswer {
        return guildIndexManager.handleGuildManagerInitIndex(actor)
    }

    /*
     功能：根据玩家 ID 查询所属公会的 ID 和名称。
     */
    fun handleGuildManagerLookupPlayerGuild(
        actor: GuildManagerActor,
        request: GuildPlayerLookupAsk,
    ): GuildPlayerLookupAnswer {
        return guildIndexManager.handleGuildManagerLookupPlayerGuild(actor, request)
    }

    /*
     功能：在全局索引中登记玩家待处理的入会申请。
     */
    fun handleGuildManagerRecordApply(
        actor: GuildManagerActor,
        request: GuildRecordApplyAsk,
    ): GuildRecordApplyAnswer {
        return guildIndexManager.handleGuildManagerRecordApply(actor, request)
    }

    /*
     功能：同步公会变更以更新全局公会索引。
     */
    suspend fun handleGuildManagerSyncIndex(
        actor: GuildManagerActor,
        request: GuildManagerSyncAsk,
    ): GuildManagerSyncAnswer {
        return guildIndexManager.handleGuildManagerSyncIndex(actor, request)
    }

    /*
     功能：将读取公会聊天历史交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorChatHistory(request: CenterGuildChatHistoryAsk): CenterGuildChatHistoryAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNoGuild).setChannel(ChatChannel.ChatGuild))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNoGuild).setChannel(ChatChannel.ChatGuild))
                .build()
    }

    /*
     功能：将发送公会聊天消息交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorChatSend(request: CenterGuildChatSendAsk): CenterGuildChatSendAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNoGuild))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNoGuild))
                .build()
    }

    /*
     功能：将申请加入公会交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorApply(request: CenterGuildApplyAsk): CenterGuildApplyAnswer {
        val guildId = request.request.guildId
        if (guildId == 0L) {
            return CenterGuildApplyAnswer.newBuilder()
                .setResponse(GuildApplyResp.newBuilder().setCode(ErrorCode.GuildNotFound))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildApplyAnswer.newBuilder()
                .setResponse(GuildApplyResp.newBuilder().setCode(ErrorCode.GuildNotFound))
                .build()
    }

    /*
     功能：将创建公会交给 GuildManagerActor 串行处理。
     */
    suspend fun callGuildManagerActorCreate(request: CenterGuildCreateAsk): CenterGuildCreateAnswer {
        return actorManagerService.callProto(GuildManagerActorId, request)
            ?: CenterGuildCreateAnswer.newBuilder()
                .setResponse(GuildCreateResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }

    /*
     功能：将解散公会交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorDisband(request: CenterGuildDisbandAsk): CenterGuildDisbandAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildDisbandAnswer.newBuilder()
                .setResponse(GuildDisbandResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildDisbandAnswer.newBuilder()
                .setResponse(GuildDisbandResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将审批入会申请交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorHandleApply(request: CenterGuildHandleApplyAsk): CenterGuildHandleApplyAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildHandleApplyAnswer.newBuilder()
                .setResponse(GuildHandleApplyResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildHandleApplyAnswer.newBuilder()
                .setResponse(GuildHandleApplyResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将查询我的公会详情交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorInfo(request: CenterGuildInfoAsk): CenterGuildInfoAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildInfoAnswer.newBuilder()
                .setResponse(GuildInfoResp.newBuilder().setCode(ErrorCode.ErrOk))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildInfoAnswer.newBuilder()
                .setResponse(GuildInfoResp.newBuilder().setCode(ErrorCode.ErrOk))
                .build()
    }

    /*
     功能：将踢出公会成员交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorKick(request: CenterGuildKickAsk): CenterGuildKickAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildKickAnswer.newBuilder()
                .setResponse(GuildKickResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildKickAnswer.newBuilder()
                .setResponse(GuildKickResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将主动退出公会交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorLeave(request: CenterGuildLeaveAsk): CenterGuildLeaveAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildLeaveAnswer.newBuilder()
                .setResponse(GuildLeaveResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildLeaveAnswer.newBuilder()
                .setResponse(GuildLeaveResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将获取公会列表或搜索交给 GuildManagerActor 串行处理。
     */
    suspend fun callGuildManagerActorList(request: CenterGuildListAsk): CenterGuildListAnswer {
        return actorManagerService.callProto(GuildManagerActorId, request)
            ?: CenterGuildListAnswer.newBuilder()
                .setResponse(GuildListResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }

    /*
     功能：将设置成员职级交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorSetRole(request: CenterGuildSetRoleAsk): CenterGuildSetRoleAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildSetRoleAnswer.newBuilder()
                .setResponse(GuildSetRoleResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildSetRoleAnswer.newBuilder()
                .setResponse(GuildSetRoleResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将转让会长交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorTransfer(request: CenterGuildTransferAsk): CenterGuildTransferAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildTransferAnswer.newBuilder()
                .setResponse(GuildTransferResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildTransferAnswer.newBuilder()
                .setResponse(GuildTransferResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将修改公会公告交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorUpdateNotice(request: CenterGuildUpdateNoticeAsk): CenterGuildUpdateNoticeAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildUpdateNoticeAnswer.newBuilder()
                .setResponse(GuildUpdateNoticeResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildUpdateNoticeAnswer.newBuilder()
                .setResponse(GuildUpdateNoticeResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将修改公会设置交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorUpdateSetting(request: CenterGuildUpdateSettingAsk): CenterGuildUpdateSettingAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildUpdateSettingAnswer.newBuilder()
                .setResponse(GuildUpdateSettingResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterGuildUpdateSettingAnswer.newBuilder()
                .setResponse(GuildUpdateSettingResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：在 GuildActor 邮箱内处理 SLG 联盟帮助队列操作。
     */
    suspend fun handleSlgGuildHelpOp(
        actor: GuildActor,
        request: CenterSlgGuildHelpOpAsk,
    ): CenterSlgGuildHelpOpAnswer {
        return guildActorManager.handleSlgGuildHelpOp(actor.state, request)
    }

    /*
     功能：在 GuildActor 邮箱内处理 SLG 联盟科技捐献。
     */
    suspend fun handleSlgGuildTechDonate(
        actor: GuildActor,
        request: CenterSlgGuildTechDonateAsk,
    ): CenterSlgGuildTechDonateAnswer {
        return guildActorManager.handleSlgGuildTechDonate(actor.state, request)
    }

    /*
     功能：将 SLG 联盟帮助操作路由至目标 GuildActor 串行处理。
     */
    suspend fun callGuildActorSlgHelpOp(request: CenterSlgGuildHelpOpAsk): CenterSlgGuildHelpOpAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterSlgGuildHelpOpAnswer.newBuilder().setCode(ErrorCode.GuildNotIn).build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterSlgGuildHelpOpAnswer.newBuilder().setCode(ErrorCode.GuildNotIn).build()
    }

    /*
     功能：将 SLG 联盟科技捐献路由至目标 GuildActor 串行处理。
     */
    suspend fun callGuildActorSlgTechDonate(request: CenterSlgGuildTechDonateAsk): CenterSlgGuildTechDonateAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(request.playerId).guildId
        if (guildId == 0L) {
            return CenterSlgGuildTechDonateAnswer.newBuilder().setCode(ErrorCode.GuildNotIn).build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), request)
            ?: CenterSlgGuildTechDonateAnswer.newBuilder().setCode(ErrorCode.GuildNotIn).build()
    }
}
