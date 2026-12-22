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
    fun handleGuildChatHistory(guildActor: GuildActor): CenterGuildChatHistoryAnswer {
        val chatHistoryResp = guildActorManager.handleGuildChatHistory(guildActor.state)
        return CenterGuildChatHistoryAnswer.newBuilder().setResponse(chatHistoryResp).build()
    }

    /*
     功能：校验公会聊天内容，保存记录并推送给公会成员。
     */
    suspend fun handleGuildChatSend(
        guildActor: GuildActor,
        centerGuildChatSendAsk: CenterGuildChatSendAsk,
    ): CenterGuildChatSendAnswer {
        val chatSendResp = guildActorManager.handleGuildChatSend(
            guildActor.state,
            centerGuildChatSendAsk.playerId,
            centerGuildChatSendAsk.request,
        )
        return CenterGuildChatSendAnswer.newBuilder().setResponse(chatSendResp).build()
    }

    /*
     功能：校验申请人和公会容量，按入会设置直接接纳或记录申请。
     */
    suspend fun handleGuildApply(
        guildActor: GuildActor,
        centerGuildApplyAsk: CenterGuildApplyAsk,
    ): CenterGuildApplyAnswer {
        val guildApplyResp = guildActorManager.handleGuildApply(guildActor.state, centerGuildApplyAsk.playerId)
        return CenterGuildApplyAnswer.newBuilder().setResponse(guildApplyResp).build()
    }

    /*
     功能：校验会名和玩家归属，建立公会并将创建者登记为会长。
     */
    suspend fun handleGuildCreate(
        guildManagerActor: GuildManagerActor,
        centerGuildCreateAsk: CenterGuildCreateAsk,
    ): CenterGuildCreateAnswer {
        val guildCreateResp = guildIndexManager.handleGuildCreate(
            guildManagerActor,
            centerGuildCreateAsk.playerId,
            centerGuildCreateAsk.request,
        )
        return CenterGuildCreateAnswer.newBuilder().setResponse(guildCreateResp).build()
    }

    /*
     功能：校验会长权限，解散公会并同步成员归属。
     */
    suspend fun handleGuildDisband(
        guildActor: GuildActor,
        centerGuildDisbandAsk: CenterGuildDisbandAsk,
    ): CenterGuildDisbandAnswer {
        val guildDisbandResp = guildActorManager.handleGuildDisband(guildActor, centerGuildDisbandAsk.playerId)
        return CenterGuildDisbandAnswer.newBuilder().setResponse(guildDisbandResp).build()
    }

    /*
     功能：校验管理权限并处理入会申请，通过时提交全局入会裁决。
     */
    suspend fun handleGuildApplyApproval(
        guildActor: GuildActor,
        centerGuildHandleApplyAsk: CenterGuildHandleApplyAsk,
    ): CenterGuildHandleApplyAnswer {
        val guildHandleApplyResp = guildActorManager.handleGuildApplyApproval(
            guildActor.state,
            centerGuildHandleApplyAsk.playerId,
            centerGuildHandleApplyAsk.request,
        )
        return CenterGuildHandleApplyAnswer.newBuilder().setResponse(guildHandleApplyResp).build()
    }

    /*
     功能：返回当前公会的成员、申请等详情。
     */
    suspend fun handleGuildInfo(guildActor: GuildActor): CenterGuildInfoAnswer {
        val guildInfoResp = guildActorManager.handleGuildInfo(guildActor.state)
        return CenterGuildInfoAnswer.newBuilder().setResponse(guildInfoResp).build()
    }

    /*
     功能：校验操作者权限，移除目标成员并同步其公会归属。
     */
    suspend fun handleGuildKick(
        guildActor: GuildActor,
        centerGuildKickAsk: CenterGuildKickAsk,
    ): CenterGuildKickAnswer {
        val guildKickResp = guildActorManager.handleGuildKick(
            guildActor.state,
            centerGuildKickAsk.playerId,
            centerGuildKickAsk.request,
        )
        return CenterGuildKickAnswer.newBuilder().setResponse(guildKickResp).build()
    }

    /*
     功能：处理成员主动退会并更新公会归属。
     */
    suspend fun handleGuildLeave(
        guildActor: GuildActor,
        centerGuildLeaveAsk: CenterGuildLeaveAsk,
    ): CenterGuildLeaveAnswer {
        val guildLeaveResp = guildActorManager.handleGuildLeave(guildActor.state, centerGuildLeaveAsk.playerId)
        return CenterGuildLeaveAnswer.newBuilder().setResponse(guildLeaveResp).build()
    }

    /*
     功能：根据筛选条件查询同区服公会索引，返回本服公会列表。
     */
    suspend fun handleGuildList(
        guildManagerActor: GuildManagerActor,
        centerGuildListAsk: CenterGuildListAsk,
    ): CenterGuildListAnswer {
        val guildListResp = guildIndexManager.handleGuildList(
            guildManagerActor,
            centerGuildListAsk.playerId,
            centerGuildListAsk.request,
        )
        return CenterGuildListAnswer.newBuilder().setResponse(guildListResp).build()
    }

    /*
     功能：校验操作者权限并更新成员职级。
     */
    suspend fun handleGuildSetRole(
        guildActor: GuildActor,
        centerGuildSetRoleAsk: CenterGuildSetRoleAsk,
    ): CenterGuildSetRoleAnswer {
        val guildSetRoleResp = guildActorManager.handleGuildSetRole(
            guildActor.state,
            centerGuildSetRoleAsk.playerId,
            centerGuildSetRoleAsk.request,
        )
        return CenterGuildSetRoleAnswer.newBuilder().setResponse(guildSetRoleResp).build()
    }

    /*
     功能：将会长职级转交给指定成员并刷新公会资料。
     */
    suspend fun handleGuildTransfer(
        guildActor: GuildActor,
        centerGuildTransferAsk: CenterGuildTransferAsk,
    ): CenterGuildTransferAnswer {
        val guildTransferResp = guildActorManager.handleGuildTransfer(
            guildActor.state,
            centerGuildTransferAsk.playerId,
            centerGuildTransferAsk.request,
        )
        return CenterGuildTransferAnswer.newBuilder().setResponse(guildTransferResp).build()
    }

    /*
     功能：校验管理权限并更新公会公告。
     */
    suspend fun handleGuildUpdateNotice(
        guildActor: GuildActor,
        centerGuildUpdateNoticeAsk: CenterGuildUpdateNoticeAsk,
    ): CenterGuildUpdateNoticeAnswer {
        val guildUpdateNoticeResp = guildActorManager.handleGuildUpdateNotice(
            guildActor.state,
            centerGuildUpdateNoticeAsk.playerId,
            centerGuildUpdateNoticeAsk.request,
        )
        return CenterGuildUpdateNoticeAnswer.newBuilder().setResponse(guildUpdateNoticeResp).build()
    }

    /*
     功能：校验管理权限并更新公会入会设置。
     */
    suspend fun handleGuildUpdateSetting(
        guildActor: GuildActor,
        centerGuildUpdateSettingAsk: CenterGuildUpdateSettingAsk,
    ): CenterGuildUpdateSettingAnswer {
        val guildUpdateSettingResp = guildActorManager.handleGuildUpdateSetting(
            guildActor.state,
            centerGuildUpdateSettingAsk.playerId,
            centerGuildUpdateSettingAsk.request,
        )
        return CenterGuildUpdateSettingAnswer.newBuilder().setResponse(guildUpdateSettingResp).build()
    }

    /*
     功能：移除已经失效的入会申请。
     */
    suspend fun handleGuildClearPendingApply(
        guildActor: GuildActor,
        guildClearApplyAsk: GuildClearApplyAsk,
    ): GuildClearApplyAnswer {
        return guildActorManager.handleGuildClearPendingApply(guildActor, guildClearApplyAsk)
    }

    /*
     功能：从 MongoDB 加载目标公会文档并初始化公会 Actor。
     */
    suspend fun handleGuildInit(
        guildActor: GuildActor,
        guildInitAsk: GuildInitAsk,
    ): GuildInitAnswer {
        return guildActorManager.handleGuildInit(guildActor, guildInitAsk)
    }

    /*
     功能：通过全局公会索引串行确认玩家归属，防止重复入会。
     */
    suspend fun handleGuildManagerCommitJoin(
        guildManagerActor: GuildManagerActor,
        guildCommitJoinAsk: GuildCommitJoinAsk,
    ): GuildCommitJoinAnswer {
        return guildIndexManager.handleGuildManagerCommitJoin(guildManagerActor, guildCommitJoinAsk)
    }

    /*
     功能：从数据库重建公会与成员的全局索引。
     */
    suspend fun handleGuildManagerInitIndex(
        guildManagerActor: GuildManagerActor,
    ): GuildManagerInitAnswer {
        return guildIndexManager.handleGuildManagerInitIndex(guildManagerActor)
    }

    /*
     功能：根据玩家 ID 查询所属公会的 ID 和名称。
     */
    fun handleGuildManagerLookupPlayerGuild(
        guildManagerActor: GuildManagerActor,
        guildPlayerLookupAsk: GuildPlayerLookupAsk,
    ): GuildPlayerLookupAnswer {
        return guildIndexManager.handleGuildManagerLookupPlayerGuild(guildManagerActor, guildPlayerLookupAsk)
    }

    /*
     功能：在全局索引中登记玩家待处理的入会申请。
     */
    fun handleGuildManagerRecordApply(
        guildManagerActor: GuildManagerActor,
        guildRecordApplyAsk: GuildRecordApplyAsk,
    ): GuildRecordApplyAnswer {
        return guildIndexManager.handleGuildManagerRecordApply(guildManagerActor, guildRecordApplyAsk)
    }

    /*
     功能：同步公会变更以更新全局公会索引。
     */
    suspend fun handleGuildManagerSyncIndex(
        guildManagerActor: GuildManagerActor,
        guildManagerSyncAsk: GuildManagerSyncAsk,
    ): GuildManagerSyncAnswer {
        return guildIndexManager.handleGuildManagerSyncIndex(guildManagerActor, guildManagerSyncAsk)
    }

    /*
     功能：将读取公会聊天历史交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorChatHistory(
        centerGuildChatHistoryAsk: CenterGuildChatHistoryAsk,
    ): CenterGuildChatHistoryAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerGuildChatHistoryAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNoGuild).setChannel(ChatChannel.ChatGuild))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildChatHistoryAsk)
            ?: CenterGuildChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNoGuild).setChannel(ChatChannel.ChatGuild))
                .build()
    }

    /*
     功能：将发送公会聊天消息交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorChatSend(centerGuildChatSendAsk: CenterGuildChatSendAsk): CenterGuildChatSendAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerGuildChatSendAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNoGuild))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildChatSendAsk)
            ?: CenterGuildChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNoGuild))
                .build()
    }

    /*
     功能：将申请加入公会交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorApply(centerGuildApplyAsk: CenterGuildApplyAsk): CenterGuildApplyAnswer {
        val guildId = centerGuildApplyAsk.request.guildId
        if (guildId == 0L) {
            return CenterGuildApplyAnswer.newBuilder()
                .setResponse(GuildApplyResp.newBuilder().setCode(ErrorCode.GuildNotFound))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildApplyAsk)
            ?: CenterGuildApplyAnswer.newBuilder()
                .setResponse(GuildApplyResp.newBuilder().setCode(ErrorCode.GuildNotFound))
                .build()
    }

    /*
     功能：将创建公会交给 GuildManagerActor 串行处理。
     */
    suspend fun callGuildManagerActorCreate(centerGuildCreateAsk: CenterGuildCreateAsk): CenterGuildCreateAnswer {
        return actorManagerService.callProto(GuildManagerActorId, centerGuildCreateAsk)
            ?: CenterGuildCreateAnswer.newBuilder()
                .setResponse(GuildCreateResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }

    /*
     功能：将解散公会交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorDisband(centerGuildDisbandAsk: CenterGuildDisbandAsk): CenterGuildDisbandAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerGuildDisbandAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildDisbandAnswer.newBuilder()
                .setResponse(GuildDisbandResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildDisbandAsk)
            ?: CenterGuildDisbandAnswer.newBuilder()
                .setResponse(GuildDisbandResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将审批入会申请交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorHandleApply(
        centerGuildHandleApplyAsk: CenterGuildHandleApplyAsk,
    ): CenterGuildHandleApplyAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerGuildHandleApplyAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildHandleApplyAnswer.newBuilder()
                .setResponse(GuildHandleApplyResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildHandleApplyAsk)
            ?: CenterGuildHandleApplyAnswer.newBuilder()
                .setResponse(GuildHandleApplyResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将查询我的公会详情交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorInfo(centerGuildInfoAsk: CenterGuildInfoAsk): CenterGuildInfoAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerGuildInfoAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildInfoAnswer.newBuilder()
                .setResponse(GuildInfoResp.newBuilder().setCode(ErrorCode.ErrOk))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildInfoAsk)
            ?: CenterGuildInfoAnswer.newBuilder()
                .setResponse(GuildInfoResp.newBuilder().setCode(ErrorCode.ErrOk))
                .build()
    }

    /*
     功能：将踢出公会成员交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorKick(centerGuildKickAsk: CenterGuildKickAsk): CenterGuildKickAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerGuildKickAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildKickAnswer.newBuilder()
                .setResponse(GuildKickResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildKickAsk)
            ?: CenterGuildKickAnswer.newBuilder()
                .setResponse(GuildKickResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将主动退出公会交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorLeave(centerGuildLeaveAsk: CenterGuildLeaveAsk): CenterGuildLeaveAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerGuildLeaveAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildLeaveAnswer.newBuilder()
                .setResponse(GuildLeaveResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildLeaveAsk)
            ?: CenterGuildLeaveAnswer.newBuilder()
                .setResponse(GuildLeaveResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将获取公会列表或搜索交给 GuildManagerActor 串行处理。
     */
    suspend fun callGuildManagerActorList(centerGuildListAsk: CenterGuildListAsk): CenterGuildListAnswer {
        return actorManagerService.callProto(GuildManagerActorId, centerGuildListAsk)
            ?: CenterGuildListAnswer.newBuilder()
                .setResponse(GuildListResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }

    /*
     功能：将设置成员职级交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorSetRole(centerGuildSetRoleAsk: CenterGuildSetRoleAsk): CenterGuildSetRoleAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerGuildSetRoleAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildSetRoleAnswer.newBuilder()
                .setResponse(GuildSetRoleResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildSetRoleAsk)
            ?: CenterGuildSetRoleAnswer.newBuilder()
                .setResponse(GuildSetRoleResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将转让会长交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorTransfer(centerGuildTransferAsk: CenterGuildTransferAsk): CenterGuildTransferAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerGuildTransferAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildTransferAnswer.newBuilder()
                .setResponse(GuildTransferResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildTransferAsk)
            ?: CenterGuildTransferAnswer.newBuilder()
                .setResponse(GuildTransferResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将修改公会公告交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorUpdateNotice(
        centerGuildUpdateNoticeAsk: CenterGuildUpdateNoticeAsk,
    ): CenterGuildUpdateNoticeAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerGuildUpdateNoticeAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildUpdateNoticeAnswer.newBuilder()
                .setResponse(GuildUpdateNoticeResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildUpdateNoticeAsk)
            ?: CenterGuildUpdateNoticeAnswer.newBuilder()
                .setResponse(GuildUpdateNoticeResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：将修改公会设置交给 GuildActor 串行处理。
     */
    suspend fun callGuildActorUpdateSetting(
        centerGuildUpdateSettingAsk: CenterGuildUpdateSettingAsk,
    ): CenterGuildUpdateSettingAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerGuildUpdateSettingAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterGuildUpdateSettingAnswer.newBuilder()
                .setResponse(GuildUpdateSettingResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerGuildUpdateSettingAsk)
            ?: CenterGuildUpdateSettingAnswer.newBuilder()
                .setResponse(GuildUpdateSettingResp.newBuilder().setCode(ErrorCode.GuildNotIn))
                .build()
    }

    /*
     功能：在 GuildActor 邮箱内处理 SLG 联盟帮助队列操作。
     */
    suspend fun handleSlgGuildHelpOp(
        guildActor: GuildActor,
        centerSlgGuildHelpOpAsk: CenterSlgGuildHelpOpAsk,
    ): CenterSlgGuildHelpOpAnswer {
        return guildActorManager.handleSlgGuildHelpOp(guildActor.state, centerSlgGuildHelpOpAsk)
    }

    /*
     功能：在 GuildActor 邮箱内处理 SLG 联盟科技捐献。
     */
    suspend fun handleSlgGuildTechDonate(
        guildActor: GuildActor,
        centerSlgGuildTechDonateAsk: CenterSlgGuildTechDonateAsk,
    ): CenterSlgGuildTechDonateAnswer {
        return guildActorManager.handleSlgGuildTechDonate(guildActor.state, centerSlgGuildTechDonateAsk)
    }

    /*
     功能：将 SLG 联盟帮助操作路由至目标 GuildActor 串行处理。
     */
    suspend fun callGuildActorSlgHelpOp(centerSlgGuildHelpOpAsk: CenterSlgGuildHelpOpAsk): CenterSlgGuildHelpOpAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerSlgGuildHelpOpAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterSlgGuildHelpOpAnswer.newBuilder().setCode(ErrorCode.GuildNotIn).build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerSlgGuildHelpOpAsk)
            ?: CenterSlgGuildHelpOpAnswer.newBuilder().setCode(ErrorCode.GuildNotIn).build()
    }

    /*
     功能：将 SLG 联盟科技捐献路由至目标 GuildActor 串行处理。
     */
    suspend fun callGuildActorSlgTechDonate(
        centerSlgGuildTechDonateAsk: CenterSlgGuildTechDonateAsk,
    ): CenterSlgGuildTechDonateAnswer {
        val guildId = callGuildManagerActorLookupPlayerGuild(centerSlgGuildTechDonateAsk.playerId).guildId
        if (guildId == 0L) {
            return CenterSlgGuildTechDonateAnswer.newBuilder().setCode(ErrorCode.GuildNotIn).build()
        }
        return actorManagerService.callProto(GuildActorId(guildId), centerSlgGuildTechDonateAsk)
            ?: CenterSlgGuildTechDonateAnswer.newBuilder().setCode(ErrorCode.GuildNotIn).build()
    }
}
