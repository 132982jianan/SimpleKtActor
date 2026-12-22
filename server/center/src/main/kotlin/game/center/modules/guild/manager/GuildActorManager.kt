package game.center.modules.guild.manager

import game.center.modules.guild.actor.GuildActor
import game.center.modules.guild.actor.GuildActorId
import game.center.modules.guild.actor.GuildActorState
import game.center.modules.guild.actor.GuildManagerActorId
import game.center.modules.player.CenterPlayerService
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.db.DbGuild
import game.common.db.model.GuildApply
import game.common.db.model.GuildMember
import game.common.db.model.slg.SlgGuildHelpData
import game.common.modules.chat.config.ChatConfigModule
import game.common.modules.id.IdService
import game.common.modules.slg.config.SlgTechConfigModule
import game.common.mongo.Db
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatMessage
import game.proto.ChatMessagePush
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GuildApplyResp
import game.proto.GuildDetail
import game.proto.GuildDisbandResp
import game.proto.GuildHandleApplyReq
import game.proto.GuildHandleApplyResp
import game.proto.GuildInfoResp
import game.proto.GuildKickReq
import game.proto.GuildKickResp
import game.proto.GuildLeaveResp
import game.proto.GuildRole
import game.proto.GuildSetRoleReq
import game.proto.GuildSetRoleResp
import game.proto.GuildTransferReq
import game.proto.GuildTransferResp
import game.proto.GuildUpdateNoticeReq
import game.proto.GuildUpdateNoticeResp
import game.proto.GuildUpdatePush
import game.proto.GuildUpdateSettingReq
import game.proto.GuildUpdateSettingResp
import game.proto.SlgGuildHelpItem
import game.rpc.proto.CenterSlgGuildHelpOpAnswer
import game.rpc.proto.CenterSlgGuildHelpOpAsk
import game.rpc.proto.CenterSlgGuildTechDonateAnswer
import game.rpc.proto.CenterSlgGuildTechDonateAsk
import game.rpc.proto.GameSlgGuildHelpAppliedAsk
import game.rpc.proto.GuildClearApplyAnswer
import game.rpc.proto.GuildClearApplyAsk
import game.rpc.proto.GuildCommitJoinAnswer
import game.rpc.proto.GuildCommitJoinAsk
import game.rpc.proto.GuildInitAnswer
import game.rpc.proto.GuildInitAsk
import game.rpc.proto.GuildManagerSyncAsk
import game.rpc.proto.GuildRecordApplyAnswer
import game.rpc.proto.GuildRecordApplyAsk
import game.rpc.proto.GuildSyncEventType
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：GuildActor 生命周期与 100% Protobuf 单个公会业务逻辑管理器。
 */
object GuildActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    // 同模块公会详情构建管理器
    private val guildDetailManager: GuildDetailManager
        get() = SingletonFactory.getInst(GuildDetailManager::class.java)

    // 跨模块玩家在线推送服务入口
    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    /*
     功能：从 MongoDB 加载目标公会文档并初始化公会 Actor。
     */
    suspend fun handleGuildInit(
        actor: GuildActor,
        request: GuildInitAsk,
    ): GuildInitAnswer {
        val loadedDbGuild = Db.dbGuild.findOne(request.guildId)
        return if (loadedDbGuild == null) {
            actor.close()
            GuildInitAnswer.newBuilder().setOk(false).build()
        } else {
            actor.state = GuildActorState(dbGuild = loadedDbGuild)
            GuildInitAnswer.newBuilder().setOk(true).build()
        }
    }

    /*
     功能：移除已经失效的入会申请。
     */
    suspend fun handleGuildClearPendingApply(
        actor: GuildActor,
        request: GuildClearApplyAsk,
    ): GuildClearApplyAnswer {
        if (actor.hasState() && request.playerId in actor.state.dbGuild.applies) {
            val updatedGuild = actor.state.dbGuild.copy(applies = actor.state.dbGuild.applies - request.playerId)
            actor.state.dbGuild = updatedGuild
            Db.dbGuild.replace(updatedGuild)
        }
        return GuildClearApplyAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：使用 Protobuf 异步拉起指定公会 Actor（从 MongoDB 加载状态）。
     */
    fun postGuildActorInit(guildId: Long) {
        actorManagerService.postProto(
            GuildActorId(guildId),
            GuildInitAsk.newBuilder().setGuildId(guildId).build(),
        )
    }

    /*
     功能：使用 Protobuf 清理指定公会的残留入会申请。
     */
    fun postGuildActorClearPendingApply(guildId: Long, playerId: Long) {
        actorManagerService.postProto(
            GuildActorId(guildId),
            GuildClearApplyAsk.newBuilder().setPlayerId(playerId).build(),
        )
    }

    /*
     功能：返回当前公会的成员、申请等详情。
     */
    suspend fun handleGuildInfo(state: GuildActorState): GuildInfoResp {
        val guildDetail = guildDetailManager.buildDetail(state.dbGuild)
        return GuildInfoResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setGuild(guildDetail)
            .build()
    }

    /*
     功能：校验申请人和公会容量，按入会设置直接接纳或记录申请。
     */
    suspend fun handleGuildApply(state: GuildActorState, applyPlayerId: Long): GuildApplyResp {
        // 1. 校验申请人区服归属、重复入会状态与公会人数上限
        val dbGuild = state.dbGuild
        val applicantBrief = centerPlayerService.getOrLoadBrief(applyPlayerId)
        val applicantSectorId = if (applicantBrief != null && applicantBrief.sectorId > 0) applicantBrief.sectorId else 1
        val guildSectorId = if (dbGuild.sectorId > 0) dbGuild.sectorId else 1
        if (applicantSectorId != guildSectorId) {
            return GuildApplyResp.newBuilder().setCode(ErrorCode.GuildNotFound).build()
        }
        if (applyPlayerId in dbGuild.members) {
            return GuildApplyResp.newBuilder().setCode(ErrorCode.GuildAlreadyIn).build()
        }
        if (dbGuild.members.size >= dbGuild.maxMembers) {
            return GuildApplyResp.newBuilder().setCode(ErrorCode.GuildFull).build()
        }

        // 2. 自动审批模式：向 GuildManagerActor 串行确认归属后直接入会自动落库并广播成员
        val now = GameClock.now()
        if (dbGuild.autoJoin) {
            //向工会管理actor发起加入请求
            val guildCommitJoinAnswer =
                actorManagerService.callProto<GuildManagerActorId, GuildCommitJoinAsk, GuildCommitJoinAnswer>(
                    GuildManagerActorId,
                    GuildCommitJoinAsk.newBuilder().setPlayerId(applyPlayerId).setGuildId(dbGuild._id).build(),
                )

            //是否加入成功
            val errorCode = guildCommitJoinAnswer?.code ?: ErrorCode.ErrServerBusy
            if (errorCode != ErrorCode.ErrOk) {
                return GuildApplyResp.newBuilder().setCode(errorCode).build()
            }

            //更新内存
            val updatedDbGuild = dbGuild.copy(
                members = dbGuild.members + (applyPlayerId to GuildMember(
                    applyPlayerId,
                    GuildRole.GuildRoleMember.number,
                    now
                )),
                applies = dbGuild.applies - applyPlayerId,
            )
            state.dbGuild = updatedDbGuild

            //入库
            Db.dbGuild.replace(updatedDbGuild)

            //通知工会管理actor更新索引
            postGuildManagerActorSyncIndex(updatedDbGuild)

            val guildDetail = guildDetailManager.buildDetail(updatedDbGuild)

            //向工会所有人广播下
            postGameGuildUpdateToMembers(updatedDbGuild, reason = "member_joined", detail = guildDetail)

            return GuildApplyResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setJoinedImmediately(true)
                .setGuild(guildDetail)
                .build()
        }

        // 3. 审核模式：在全局索引登记申请并持久化至公会待审批列表
        val recordResp =
            actorManagerService.callProto<GuildManagerActorId, GuildRecordApplyAsk, GuildRecordApplyAnswer>(
                GuildManagerActorId,
                GuildRecordApplyAsk.newBuilder().setPlayerId(applyPlayerId).setGuildId(dbGuild._id).build(),
            )
        val code = recordResp?.code ?: ErrorCode.ErrServerBusy
        if (code != ErrorCode.ErrOk) {
            return GuildApplyResp.newBuilder().setCode(code).build()
        }

        val updatedGuild = dbGuild.copy(applies = dbGuild.applies + (applyPlayerId to GuildApply(applyPlayerId, now)))
        state.dbGuild = updatedGuild
        Db.dbGuild.replace(updatedGuild)
        postGameGuildUpdateToMembers(updatedGuild, reason = "new_apply")
        return GuildApplyResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setJoinedImmediately(false)
            .build()
    }

    /*
     功能：校验管理权限并处理入会申请，通过时提交全局入会裁决。
     */
    suspend fun handleGuildApplyApproval(
        state: GuildActorState,
        operatorId: Long,
        request: GuildHandleApplyReq,
    ): GuildHandleApplyResp {
        // 1. 校验审批人副会长及以上权限以及目标申请是否存在
        val guildDocument = state.dbGuild
        val operator = guildDocument.members[operatorId]
        if (operator == null || operator.role < GuildRole.GuildRoleViceLeader.number) {
            return GuildHandleApplyResp.newBuilder().setCode(ErrorCode.GuildNoPermission).build()
        }

        val applicantId = request.applicantId
        if (applicantId !in guildDocument.applies) {
            return GuildHandleApplyResp.newBuilder().setCode(ErrorCode.GuildApplyNotFound).build()
        }

        // 2. 拒绝分支：移除申请、同步清理全局待审索引并广播公会更新
        if (!request.accept) {
            val updatedGuild = guildDocument.copy(applies = guildDocument.applies - applicantId)
            state.dbGuild = updatedGuild
            Db.dbGuild.replace(updatedGuild)
            actorManagerService.postProto(
                GuildManagerActorId,
                GuildManagerSyncAsk.newBuilder()
                    .setEvent(GuildSyncEventType.GuildSyncApplyRemoved)
                    .setGuildId(guildDocument._id)
                    .setPlayerId(applicantId)
                    .build(),
            )
            postGameGuildUpdateToMembers(updatedGuild, reason = "apply_rejected")
            return GuildHandleApplyResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        }

        // 3. 同意分支：校验容量并向 GuildManagerActor 提交全局原子入会裁决
        if (guildDocument.members.size >= guildDocument.maxMembers) {
            return GuildHandleApplyResp.newBuilder().setCode(ErrorCode.GuildFull).build()
        }

        val commit = actorManagerService.callProto<GuildManagerActorId, GuildCommitJoinAsk, GuildCommitJoinAnswer>(
            GuildManagerActorId,
            GuildCommitJoinAsk.newBuilder().setPlayerId(applicantId).setGuildId(guildDocument._id).build(),
        )
        val code = commit?.code ?: ErrorCode.ErrServerBusy
        if (code != ErrorCode.ErrOk) {
            val cleaned = guildDocument.copy(applies = guildDocument.applies - applicantId)
            state.dbGuild = cleaned
            Db.dbGuild.replace(cleaned)
            return GuildHandleApplyResp.newBuilder().setCode(code).build()
        }

        // 4. 写入新成员并持久化，同步更新全局索引并广播成员变动
        val now = GameClock.now()
        val updatedGuild = guildDocument.copy(
            members = guildDocument.members + (applicantId to GuildMember(
                applicantId,
                GuildRole.GuildRoleMember.number,
                now
            )),
            applies = guildDocument.applies - applicantId,
        )
        state.dbGuild = updatedGuild
        Db.dbGuild.replace(updatedGuild)
        postGuildManagerActorSyncIndex(updatedGuild)
        postGameGuildUpdateToMembers(updatedGuild, reason = "member_joined")
        return GuildHandleApplyResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验操作者权限，移除目标成员并同步其公会归属。
     */
    suspend fun handleGuildKick(
        state: GuildActorState,
        operatorId: Long,
        request: GuildKickReq,
    ): GuildKickResp {
        // 1. 校验操作者管理权限、目标成员身份及职级压制关系
        val guildDocument = state.dbGuild
        val operator = guildDocument.members[operatorId]

        val targetPlayerId = request.targetPlayerId
        val targetMember = guildDocument.members[targetPlayerId]
        if (operator == null || operator.role < GuildRole.GuildRoleViceLeader.number) {
            return GuildKickResp.newBuilder().setCode(ErrorCode.GuildNoPermission).build()
        }
        if (targetMember == null) {
            return GuildKickResp.newBuilder().setCode(ErrorCode.GuildTargetNotMember).build()
        }
        if (targetPlayerId == operatorId || operator.role <= targetMember.role) {
            return GuildKickResp.newBuilder().setCode(ErrorCode.GuildNoPermission).build()
        }

        // 2. 从成员列表中移除目标并持久化，同步更新全局归属索引
        val updatedGuild = guildDocument.copy(members = guildDocument.members - targetPlayerId)
        state.dbGuild = updatedGuild
        Db.dbGuild.replace(updatedGuild)

        val briefIndex = guildDetailManager.buildBriefIndex(updatedGuild)
        actorManagerService.postProto(
            GuildManagerActorId,
            GuildManagerSyncAsk.newBuilder()
                .setEvent(GuildSyncEventType.GuildSyncMemberRemoved)
                .setGuildId(guildDocument._id)
                .setPlayerId(targetPlayerId)
                .setBrief(briefIndex)
                .build(),
        )

        // 3. 推送被踢通知给目标玩家并广播剩余公会成员刷新详情
        centerPlayerService.postGamePushToPlayer(
            targetPlayerId,
            GuildUpdatePush.newBuilder()
                .setGuildId(guildDocument._id)
                .setKicked(true)
                .setReason("您已被移出公会")
                .build(),
        )
        postGameGuildUpdateToMembers(updatedGuild, reason = "member_kicked")
        return GuildKickResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：处理成员主动退会并更新公会归属。
     */
    suspend fun handleGuildLeave(state: GuildActorState, playerId: Long): GuildLeaveResp {
        // 1. 校验成员身份并拦截会长直接退会
        val guildDocument = state.dbGuild
        val member = guildDocument.members[playerId]
            ?: return GuildLeaveResp.newBuilder().setCode(ErrorCode.GuildNotIn).build()
        if (member.role == GuildRole.GuildRoleLeader.number) {
            return GuildLeaveResp.newBuilder().setCode(ErrorCode.GuildLeaderCannotLeave).build()
        }

        // 2. 移除成员并持久化，同步更新全局索引并广播剩余成员
        val updatedGuild = guildDocument.copy(members = guildDocument.members - playerId)
        state.dbGuild = updatedGuild
        Db.dbGuild.replace(updatedGuild)

        val briefIndex = guildDetailManager.buildBriefIndex(updatedGuild)
        actorManagerService.postProto(
            GuildManagerActorId,
            GuildManagerSyncAsk.newBuilder()
                .setEvent(GuildSyncEventType.GuildSyncMemberRemoved)
                .setGuildId(guildDocument._id)
                .setPlayerId(playerId)
                .setBrief(briefIndex)
                .build(),
        )
        postGameGuildUpdateToMembers(updatedGuild, reason = "member_left")
        return GuildLeaveResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验管理权限并更新公会公告。
     */
    suspend fun handleGuildUpdateNotice(
        state: GuildActorState,
        operatorId: Long,
        request: GuildUpdateNoticeReq,
    ): GuildUpdateNoticeResp {
        // 1. 校验操作者副会长及以上权限
        val guildDocument = state.dbGuild
        val operator = guildDocument.members[operatorId]
        if (operator == null || operator.role < GuildRole.GuildRoleViceLeader.number) {
            return GuildUpdateNoticeResp.newBuilder().setCode(ErrorCode.GuildNoPermission).build()
        }

        // 2. 截断并持久化新公告，同步全局索引并广播公会成员
        val updatedGuild = guildDocument.copy(notice = request.notice.trim().take(200))
        state.dbGuild = updatedGuild
        Db.dbGuild.replace(updatedGuild)
        postGuildManagerActorSyncIndex(updatedGuild)
        postGameGuildUpdateToMembers(updatedGuild, reason = "notice_updated")
        return GuildUpdateNoticeResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验管理权限并更新公会入会设置。
     */
    suspend fun handleGuildUpdateSetting(
        state: GuildActorState,
        operatorId: Long,
        request: GuildUpdateSettingReq,
    ): GuildUpdateSettingResp {
        // 1. 校验操作者副会长及以上权限
        val guildDocument = state.dbGuild
        val operator = guildDocument.members[operatorId]
        if (operator == null || operator.role < GuildRole.GuildRoleViceLeader.number) {
            return GuildUpdateSettingResp.newBuilder().setCode(ErrorCode.GuildNoPermission).build()
        }

        // 2. 更新自动入会开关并落库，同步全局索引与成员视图
        val updatedGuild = guildDocument.copy(autoJoin = request.autoJoin)
        state.dbGuild = updatedGuild
        Db.dbGuild.replace(updatedGuild)
        postGuildManagerActorSyncIndex(updatedGuild)
        postGameGuildUpdateToMembers(updatedGuild, reason = "setting_updated")
        return GuildUpdateSettingResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验操作者权限并更新成员职级。
     */
    suspend fun handleGuildSetRole(
        state: GuildActorState,
        operatorId: Long,
        request: GuildSetRoleReq,
    ): GuildSetRoleResp {
        // 1. 校验会长权限、目标成员合法性及可设置的职级范围
        val guildDocument = state.dbGuild
        val operator = guildDocument.members[operatorId]
        if (operator == null || operator.role != GuildRole.GuildRoleLeader.number) {
            return GuildSetRoleResp.newBuilder().setCode(ErrorCode.GuildNoPermission).build()
        }

        val targetPlayerId = request.targetPlayerId
        val targetMember = guildDocument.members[targetPlayerId]
        if (targetMember == null) {
            return GuildSetRoleResp.newBuilder().setCode(ErrorCode.GuildTargetNotMember).build()
        }
        if (targetPlayerId == operatorId) {
            return GuildSetRoleResp.newBuilder().setCode(ErrorCode.GuildNoPermission).build()
        }
        if (request.role != GuildRole.GuildRoleMember && request.role != GuildRole.GuildRoleViceLeader) {
            return GuildSetRoleResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }

        // 2. 更新目标成员职级并落库，广播通知公会成员刷新
        val updatedGuild =
            guildDocument.copy(members = guildDocument.members + (targetPlayerId to targetMember.copy(role = request.role.number)))
        state.dbGuild = updatedGuild
        Db.dbGuild.replace(updatedGuild)
        postGameGuildUpdateToMembers(updatedGuild, reason = "role_updated")
        return GuildSetRoleResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：将会长职级转交给指定成员并刷新公会资料。
     */
    suspend fun handleGuildTransfer(
        state: GuildActorState,
        operatorId: Long,
        request: GuildTransferReq,
    ): GuildTransferResp {
        // 1. 校验会长身份以及目标继任成员合法性
        val guildDocument = state.dbGuild
        val operator = guildDocument.members[operatorId]
        if (operator == null || operator.role != GuildRole.GuildRoleLeader.number) {
            return GuildTransferResp.newBuilder().setCode(ErrorCode.GuildNoPermission).build()
        }

        val targetPlayerId = request.targetPlayerId
        val targetMember = guildDocument.members[targetPlayerId]
        if (targetMember == null || targetPlayerId == operatorId) {
            return GuildTransferResp.newBuilder().setCode(ErrorCode.GuildTargetNotMember).build()
        }

        // 2. 交换双方职级并落库，同步更新全局会长索引并广播成员
        val updatedGuild = guildDocument.copy(
            members = guildDocument.members +
                    (operatorId to operator.copy(role = GuildRole.GuildRoleMember.number)) +
                    (targetPlayerId to targetMember.copy(role = GuildRole.GuildRoleLeader.number)),
        )
        state.dbGuild = updatedGuild
        Db.dbGuild.replace(updatedGuild)
        postGuildManagerActorSyncIndex(updatedGuild)
        postGameGuildUpdateToMembers(updatedGuild, reason = "leader_transferred")
        return GuildTransferResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验会长权限，解散公会并同步成员归属。
     */
    suspend fun handleGuildDisband(
        actor: GuildActor,
        operatorId: Long,
    ): GuildDisbandResp {
        // 1. 校验会长解散权限并提取全体成员与待审申请人列表
        val state = actor.state
        val guildDocument = state.dbGuild
        val operator = guildDocument.members[operatorId]
        if (operator == null || operator.role != GuildRole.GuildRoleLeader.number) {
            return GuildDisbandResp.newBuilder().setCode(ErrorCode.GuildNoPermission).build()
        }

        val memberIds = guildDocument.members.keys.toList()
        val applicantIds = guildDocument.applies.keys.toList()

        // 2. 删除公会文档与名称唯一占位，并通知 GuildManagerActor 清理全局索引
        Db.dbGuild.delete(guildDocument._id)
        Db.dbGuildName.delete(guildDetailManager.normalizeName(guildDocument.name))

        actorManagerService.postProto(
            GuildManagerActorId,
            GuildManagerSyncAsk.newBuilder()
                .setEvent(GuildSyncEventType.GuildSyncDisbanded)
                .setGuildId(guildDocument._id)
                .addAllAllMemberIds(memberIds)
                .addAllAllApplicantIds(applicantIds)
                .build(),
        )

        // 3. 向全体原成员推送解散通知并关闭当前 GuildActor
        val push = GuildUpdatePush.newBuilder()
            .setGuildId(guildDocument._id)
            .setDisbanded(true)
            .setReason("公会已由会长解散")
            .build()
        for (mid in memberIds) {
            centerPlayerService.postGamePushToPlayer(mid, push)
        }

        logger.info { "公会已解散: guildId=${guildDocument._id}, name=${guildDocument.name}, by=$operatorId" }
        actor.close()
        return GuildDisbandResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：校验公会聊天内容，保存记录并推送给公会成员。
     */
    suspend fun handleGuildChatSend(
        state: GuildActorState,
        senderId: Long,
        request: ChatSendReq,
    ): ChatSendResp {
        // 1. 校验发送者成员身份以及聊天内容非空且未超长
        val guildDocument = state.dbGuild
        if (senderId !in guildDocument.members) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatNoGuild).build()
        }

        val content = request.content.trim()
        if (content.isEmpty()) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatEmptyContent).build()
        }
        if (content.length > ChatConfigModule.chatMaxContentLen) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatTooLong).build()
        }

        // 2. 构造公会聊天消息并写入内存环形历史缓存
        val senderName = centerPlayerService.getOrLoadBrief(senderId)?.nickname ?: senderId.toString()
        val chatMsg = ChatMessage.newBuilder()
            .setMsgUid(idService.newChatId())
            .setChannel(ChatChannel.ChatGuild)
            .setSenderId(senderId)
            .setSenderName(senderName)
            .setTargetId(guildDocument._id)
            .setContent(content)
            .setTimestamp(GameClock.nowMillis())
            .build()

        state.chatHistory.addLast(chatMsg)
        while (state.chatHistory.size > ChatConfigModule.chatHistoryLimit) {
            state.chatHistory.removeFirst()
        }

        // 3. 向公会全体成员推送新聊天消息
        val push = ChatMessagePush.newBuilder().setMessage(chatMsg).build()
        for (memberId in guildDocument.members.keys) {
            centerPlayerService.postGamePushToPlayer(memberId, push)
        }
        return ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：返回当前公会的最近聊天记录。
     */
    fun handleGuildChatHistory(state: GuildActorState): ChatHistoryResp {
        return ChatHistoryResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setChannel(ChatChannel.ChatGuild)
            .setTargetId(state.dbGuild._id)
            .addAllMessages(state.chatHistory)
            .build()
    }

    /*
     功能：同步公会变更以更新全局公会索引。
     */
    private suspend fun postGuildManagerActorSyncIndex(dbGuild: DbGuild) {
        val briefIndex = guildDetailManager.buildBriefIndex(dbGuild)
        actorManagerService.postProto(
            GuildManagerActorId,
            GuildManagerSyncAsk.newBuilder()
                .setEvent(GuildSyncEventType.GuildSyncIndexUpdated)
                .setGuildId(dbGuild._id)
                .setBrief(briefIndex)
                .build(),
        )
    }

    /*
     功能：通知相关成员刷新公会资料。
     */
    private suspend fun postGameGuildUpdateToMembers(
        dbGuild: DbGuild,
        reason: String,
        detail: GuildDetail? = null,
    ) {
        // 1. 构造公会最新详情推送包
        val resolvedDetail = detail ?: guildDetailManager.buildDetail(dbGuild)
        val push = GuildUpdatePush.newBuilder()
            .setGuildId(dbGuild._id)
            .setReason(reason)
            .setGuild(resolvedDetail)
            .build()
        // 2. 逐个异步推送给公会全体在线成员
        for (memberId in dbGuild.members.keys) {
            centerPlayerService.postGamePushToPlayer(memberId, push)
        }
    }

    /*
     功能：处理 SLG 联盟帮助队列查询、发起求助与一键帮助全部盟友（异步通知受助者 Game 缩短队列时间）。
     */
    suspend fun handleSlgGuildHelpOp(
        state: GuildActorState,
        ask: CenterSlgGuildHelpOpAsk,
    ): CenterSlgGuildHelpOpAnswer {
        // 1. 校验请求玩家属于当前联盟
        val dbGuild = state.dbGuild
        if (ask.playerId !in dbGuild.members) {
            return CenterSlgGuildHelpOpAnswer.newBuilder().setCode(ErrorCode.GuildNotIn).build()
        }
        val helps = dbGuild.slgHelps.toMutableList()
        var helpedCount = 0

        // 2. 按操作类型分流：发起新求助（保留最近 50 条）或一键帮助全部可助盟友并通知受助者 Game
        when (ask.opType) {
            1 -> {
                if (ask.queueId.isNotBlank() && helps.none { it.playerId == ask.playerId && it.queueId == ask.queueId }) {
                    helps.add(
                        SlgGuildHelpData(
                            helpId = "${ask.playerId}_${ask.queueId}",
                            playerId = ask.playerId,
                            nickname = ask.nickname,
                            queueId = ask.queueId,
                            queueType = ask.queueType,
                            helpCount = 0,
                            maxHelpCount = ask.maxHelpCount.coerceAtLeast(1),
                        ),
                    )
                    val updatedGuild = dbGuild.copy(slgHelps = helps.takeLast(50))
                    state.dbGuild = updatedGuild
                    Db.dbGuild.replace(updatedGuild)
                }
            }
            2 -> {
                val updatedList = ArrayList<SlgGuildHelpData>(helps.size)
                val notifyTargets = ArrayList<Pair<Long, String>>()
                for (item in helps) {
                    if (item.playerId != ask.playerId && ask.playerId !in item.helperPlayerIds && item.helpCount < item.maxHelpCount) {
                        val nextCount = item.helpCount + 1
                        helpedCount++
                        notifyTargets.add(item.playerId to item.queueId)
                        if (nextCount < item.maxHelpCount) {
                            updatedList.add(
                                item.copy(
                                    helpCount = nextCount,
                                    helperPlayerIds = item.helperPlayerIds + ask.playerId,
                                ),
                            )
                        }
                    } else {
                        updatedList.add(item)
                    }
                }
                if (helpedCount == 0) {
                    return CenterSlgGuildHelpOpAnswer.newBuilder().setCode(ErrorCode.SlgGuildHelpNothing).build()
                }
                val updatedGuild = dbGuild.copy(slgHelps = updatedList)
                state.dbGuild = updatedGuild
                Db.dbGuild.replace(updatedGuild)
                for ((targetPlayerId, queueId) in notifyTargets) {
                    val gameNodeId = centerPlayerService.getOnlineGameNodeId(targetPlayerId) ?: continue
                    Cluster.postGame(gameNodeId) { stub ->
                        stub.notifySlgGuildHelpApplied(
                            GameSlgGuildHelpAppliedAsk.newBuilder()
                                .setPlayerId(targetPlayerId)
                                .setQueueId(queueId)
                                .setHelpCount(1)
                                .build(),
                        )
                    }
                }
            }
        }

        // 3. 过滤并返回当前玩家仍可协助的盟友求助列表
        val respBuilder = CenterSlgGuildHelpOpAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setHelpedCount(helpedCount)
        for (item in state.dbGuild.slgHelps) {
            if (item.playerId != ask.playerId && ask.playerId !in item.helperPlayerIds && item.helpCount < item.maxHelpCount) {
                respBuilder.addItems(
                    SlgGuildHelpItem.newBuilder()
                        .setHelpId(item.helpId)
                        .setPlayerId(item.playerId)
                        .setNickname(item.nickname)
                        .setQueueId(item.queueId)
                        .setQueueType(item.queueType)
                        .setHelpCount(item.helpCount)
                        .setMaxHelpCount(item.maxHelpCount)
                        .build(),
                )
            }
        }
        return respBuilder.build()
    }

    /*
     功能：处理 SLG 联盟科技捐献，累计经验自动升级联盟科技并持久化。
     */
    suspend fun handleSlgGuildTechDonate(
        state: GuildActorState,
        ask: CenterSlgGuildTechDonateAsk,
    ): CenterSlgGuildTechDonateAnswer {
        // 1. 校验成员身份、联盟科技配置以及是否已达满级
        val dbGuild = state.dbGuild
        if (ask.playerId !in dbGuild.members) {
            return CenterSlgGuildTechDonateAnswer.newBuilder().setCode(ErrorCode.GuildNotIn).build()
        }
        val techCfg = SlgTechConfigModule.getConfig(ask.techId)
        if (techCfg == null || techCfg.category != SlgTechConfigModule.CATEGORY_ALLIANCE) {
            return CenterSlgGuildTechDonateAnswer.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        val levels = dbGuild.slgTechLevels.toMutableMap()
        val exps = dbGuild.slgTechExp.toMutableMap()
        var lv = levels[ask.techId] ?: 0
        if (lv >= techCfg.maxLevel) {
            return CenterSlgGuildTechDonateAnswer.newBuilder().setCode(ErrorCode.SlgTechMaxLevel).build()
        }
        // 2. 累加科技经验并判定是否触发自动升级
        var exp = (exps[ask.techId] ?: 0L) + ask.expGain.coerceAtLeast(100L)
        val needExp = (lv + 1) * 1000L
        if (exp >= needExp) {
            exp -= needExp
            lv++
        }
        // 3. 持久化最新联盟科技等级与经验并返回全量科技快照
        levels[ask.techId] = lv
        exps[ask.techId] = exp
        val updatedGuild = dbGuild.copy(slgTechLevels = levels, slgTechExp = exps)
        state.dbGuild = updatedGuild
        Db.dbGuild.replace(updatedGuild)
        return CenterSlgGuildTechDonateAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .putAllGuildTechLevels(levels)
            .putAllGuildTechExp(exps)
            .build()
    }
}
