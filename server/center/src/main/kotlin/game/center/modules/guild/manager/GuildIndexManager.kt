package game.center.modules.guild.manager

import game.center.modules.guild.actor.GuildActor
import game.center.modules.guild.actor.GuildManagerActor
import game.center.modules.guild.actor.GuildManagerActorId
import game.center.modules.guild.actor.GuildManagerActorState
import game.center.modules.player.CenterPlayerService
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.db.DbGuild
import game.common.db.DbGuildName
import game.common.db.model.GuildMember
import game.common.modules.guild.config.GuildConfigModule
import game.common.modules.id.IdService
import game.common.mongo.Db
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ErrorCode
import game.proto.GuildBrief
import game.proto.GuildCreateReq
import game.proto.GuildCreateResp
import game.proto.GuildListReq
import game.proto.GuildListResp
import game.proto.GuildRole
import game.rpc.proto.GuildCommitJoinAnswer
import game.rpc.proto.GuildCommitJoinAsk
import game.rpc.proto.GuildManagerInitAnswer
import game.rpc.proto.GuildManagerInitAsk
import game.rpc.proto.GuildManagerSyncAnswer
import game.rpc.proto.GuildManagerSyncAsk
import game.rpc.proto.GuildPlayerLookupAnswer
import game.rpc.proto.GuildPlayerLookupAsk
import game.rpc.proto.GuildRecordApplyAnswer
import game.rpc.proto.GuildRecordApplyAsk
import game.rpc.proto.GuildSyncEventType
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：GuildManagerActor 生命周期与 100% Protobuf 全局公会索引/并发入会原子裁决管理器。
 */
object GuildIndexManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    // 同模块单个公会 Actor 管理器
    private val guildActorManager: GuildActorManager
        get() = SingletonFactory.getInst(GuildActorManager::class.java)

    // 同模块公会详情组装管理器
    private val guildDetailManager: GuildDetailManager
        get() = SingletonFactory.getInst(GuildDetailManager::class.java)

    // 跨模块玩家在线推送服务入口
    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    // 为新公会分配持久化的全局编号。
    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    /*
     功能：从数据库重建公会与成员的全局索引。
     */
    suspend fun handleGuildManagerInitIndex(
        actor: GuildManagerActor,
    ): GuildManagerInitAnswer {
        val state = GuildManagerActorState()
        actor.state = state
        loadAllFromDb(state)
        return GuildManagerInitAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：确保 GuildManagerActor 状态已初始化。
     */
    private fun ensureState(actor: GuildManagerActor): GuildManagerActorState {
        if (!actor.hasState()) {
            actor.state = GuildManagerActorState()
        }
        return actor.state
    }

    /*
     功能：根据玩家 ID 查询所属公会的 ID 和名称。
     */
    fun handleGuildManagerLookupPlayerGuild(
        actor: GuildManagerActor,
        request: GuildPlayerLookupAsk,
    ): GuildPlayerLookupAnswer {
        // 1. 从全局归属表查询玩家所在公会 ID 及其名称
        val state = ensureState(actor)
        val guildId = state.playerId2GuildIdMap[request.playerId] ?: 0L
        val guildName = if (guildId != 0L) {
            state.guildId2GuildBriefIndexMap[guildId]?.name ?: ""
        } else {
            ""
        }
        // 2. 组装玩家公会归属查询响应
        return GuildPlayerLookupAnswer.newBuilder()
            .setGuildId(guildId)
            .setGuildName(guildName)
            .build()
    }

    /*
     功能：在全局索引中登记玩家待处理的入会申请。
     */
    fun handleGuildManagerRecordApply(
        actor: GuildManagerActor,
        request: GuildRecordApplyAsk,
    ): GuildRecordApplyAnswer {
        // 1. 校验玩家尚未入会且目标公会存在，通过则登记待审申请集合
        val state = ensureState(actor)
        val code = if (request.playerId in state.playerId2GuildIdMap) {
            ErrorCode.GuildAlreadyIn
        } else if (request.guildId !in state.guildId2GuildBriefIndexMap) {
            ErrorCode.GuildNotFound
        } else {
            state.playerId2PendingApplyGuildIdSetMap.computeIfAbsent(request.playerId) { mutableSetOf() }.add(request.guildId)
            ErrorCode.ErrOk
        }
        // 2. 返回申请登记结果码
        return GuildRecordApplyAnswer.newBuilder().setCode(code).build()
    }

    /*
     功能：通过全局公会索引串行确认玩家归属，防止重复入会。
     */
    suspend fun handleGuildManagerCommitJoin(
        actor: GuildManagerActor,
        request: GuildCommitJoinAsk,
    ): GuildCommitJoinAnswer {
        return handleCommitJoin(ensureState(actor), request.playerId, request.guildId)
    }

    /*
     功能：同步公会变更以更新全局公会索引。
     */
    suspend fun handleGuildManagerSyncIndex(
        actor: GuildManagerActor,
        request: GuildManagerSyncAsk,
    ): GuildManagerSyncAnswer {
        handleSync(ensureState(actor), request)
        return GuildManagerSyncAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：通过 Protobuf 触发从 MongoDB 重建全局公会索引并拉起已有 GuildActor。
     */
    suspend fun callGuildManagerActorInitFromDatabase() {
        actorManagerService.callProto<GuildManagerActorId, GuildManagerInitAsk, GuildManagerInitAnswer>(
            GuildManagerActorId,
            GuildManagerInitAsk.getDefaultInstance(),
        )
    }

    /*
     功能：使用 Protobuf 查询玩家当前所属公会归属。
     */
    suspend fun callGuildManagerActorLookupPlayerGuild(playerId: Long): GuildPlayerLookupAnswer {
        return actorManagerService.callProto(
            GuildManagerActorId,
            GuildPlayerLookupAsk.newBuilder().setPlayerId(playerId).build(),
        ) ?: GuildPlayerLookupAnswer.getDefaultInstance()
    }

    /*
     功能：加载公会文档，重建会名、成员和待审批索引并启动公会 Actor。
     */
    private suspend fun loadAllFromDb(state: GuildManagerActorState) {
        // 1. 全量读取持久化公会文档并逐个重建简要索引、会名索引、成员与待审索引
        val guilds = Db.dbGuild.findAll()
        for (dbGuild in guilds) {
            val briefIndex = guildDetailManager.buildBriefIndex(dbGuild)
            state.guildId2GuildBriefIndexMap[dbGuild._id] = briefIndex
            state.guildName2GuildIdMap[guildDetailManager.normalizeName(dbGuild.name)] = dbGuild._id
            for (memberId in dbGuild.members.keys) {
                state.playerId2GuildIdMap[memberId] = dbGuild._id
            }
            for (applicantId in dbGuild.applies.keys) {
                state.playerId2PendingApplyGuildIdSetMap.computeIfAbsent(applicantId) { mutableSetOf() }.add(dbGuild._id)
            }
            // 2. 异步拉起对应的 GuildActor 预热内存状态
            guildActorManager.postGuildActorInit(dbGuild._id)
        }
        logger.info { "GuildManagerActor 启动加载完成: guilds=${guilds.size}, members=${state.playerId2GuildIdMap.size}" }
    }

    /*
     功能：确认玩家尚未入会，写入归属并清理其他公会的待审批申请。
     */
    private suspend fun handleCommitJoin(
        state: GuildManagerActorState,
        playerId: Long,
        guildId: Long,
    ): GuildCommitJoinAnswer {
        // 1. 串行校验玩家未加入任何公会且目标公会存在，并锁定全局归属
        if (playerId in state.playerId2GuildIdMap) {
            return GuildCommitJoinAnswer.newBuilder().setCode(ErrorCode.GuildAlreadyIn).build()
        }
        val guildBriefIndex = state.guildId2GuildBriefIndexMap[guildId]
            ?: return GuildCommitJoinAnswer.newBuilder().setCode(ErrorCode.GuildNotFound).build()

        state.playerId2GuildIdMap[playerId] = guildId

        // 2. 异步清理该玩家在其他公会的残留入会申请
        val residualApplyGuildIds = state.playerId2PendingApplyGuildIdSetMap.remove(playerId)
        if (residualApplyGuildIds != null) {
            for (otherGuildId in residualApplyGuildIds) {
                if (otherGuildId != guildId) {
                    guildActorManager.postGuildActorClearPendingApply(otherGuildId, playerId)
                }
            }
        }

        // 3. 通知玩家所在 Game 节点刷新公会归属信息
        centerPlayerService.postGameGuildChanged(playerId, guildId, guildBriefIndex.name)
        return GuildCommitJoinAnswer.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：根据公会变更事件维护全局索引。
     */
    private suspend fun handleSync(state: GuildManagerActorState, req: GuildManagerSyncAsk) {
        // 1. 按同步事件类型分流更新全局公会简要索引、成员归属或待审申请映射
        when (req.event) {
            GuildSyncEventType.GuildSyncIndexUpdated -> {
                if (req.hasBrief()) {
                    state.guildId2GuildBriefIndexMap[req.guildId] = req.brief
                    state.guildName2GuildIdMap[guildDetailManager.normalizeName(req.brief.name)] = req.guildId
                }
            }

            GuildSyncEventType.GuildSyncMemberRemoved -> {
                // 2. 成员离会/被踢：清理归属映射、通知 Game 置空公会并刷新公会人数摘要
                val memberPlayerId = req.playerId
                if (memberPlayerId != 0L) {
                    if (state.playerId2GuildIdMap[memberPlayerId] == req.guildId) {
                        state.playerId2GuildIdMap.remove(memberPlayerId)
                    }
                    centerPlayerService.postGameGuildChanged(memberPlayerId, 0L, "")
                }
                if (req.hasBrief()) {
                    state.guildId2GuildBriefIndexMap[req.guildId] = req.brief
                }
            }

            GuildSyncEventType.GuildSyncApplyRemoved -> {
                val applicantPlayerId = req.playerId
                if (applicantPlayerId != 0L) {
                    state.playerId2PendingApplyGuildIdSetMap[applicantPlayerId]?.remove(req.guildId)
                }
            }

            GuildSyncEventType.GuildSyncDisbanded -> {
                // 2. 公会解散：移除公会与会名索引，批量清空所有原成员归属与待审申请
                val removedGuildBriefIndex = state.guildId2GuildBriefIndexMap.remove(req.guildId)
                if (removedGuildBriefIndex != null) {
                    state.guildName2GuildIdMap.remove(guildDetailManager.normalizeName(removedGuildBriefIndex.name))
                }
                for (memberPlayerId in req.allMemberIdsList) {
                    if (state.playerId2GuildIdMap[memberPlayerId] == req.guildId) {
                        state.playerId2GuildIdMap.remove(memberPlayerId)
                    }
                    centerPlayerService.postGameGuildChanged(memberPlayerId, 0L, "")
                }
                for (applicantPlayerId in req.allApplicantIdsList) {
                    state.playerId2PendingApplyGuildIdSetMap[applicantPlayerId]?.remove(req.guildId)
                }
            }

            else -> Unit
        }
    }

    /*
     功能：根据筛选条件查询同区服公会索引，返回本服隔离后的公会列表。
     */
    suspend fun handleGuildList(
        actor: GuildManagerActor,
        playerId: Long,
        request: GuildListReq,
    ): GuildListResp {
        // 1. 准备检索关键词、玩家已申请集合以及玩家所属区服 ID
        val state = ensureState(actor)
        val keyword = request.keyword.trim().lowercase()
        val myPendingApplyGuildIds = state.playerId2PendingApplyGuildIdSetMap[playerId] ?: emptySet()
        val playerBrief = try {
            centerPlayerService.getOrLoadBrief(playerId)
        } catch (_: Exception) {
            null
        }
        val playerSectorId = if (playerBrief != null && playerBrief.sectorId > 0) playerBrief.sectorId else 1

        // 2. 按同区服隔离与关键词条件过滤公会，并按成员人数降序排列
        val filteredGuildBriefs = state.guildId2GuildBriefIndexMap.values.filter { brief ->
            val guildSector = if (brief.sectorId > 0) brief.sectorId else 1
            guildSector == playerSectorId &&
                (keyword.isEmpty() || brief.name.lowercase().contains(keyword) || brief.guildId.toString().contains(keyword))
        }.sortedByDescending { it.memberCount }

        // 3. 组装公会列表协议并标记当前玩家的申请状态
        val responseBuilder = GuildListResp.newBuilder().setCode(ErrorCode.ErrOk)
        for (guildBriefIndex in filteredGuildBriefs) {
            responseBuilder.addGuilds(
                GuildBrief.newBuilder()
                    .setGuildId(guildBriefIndex.guildId)
                    .setName(guildBriefIndex.name)
                    .setNotice(guildBriefIndex.notice)
                    .setMemberCount(guildBriefIndex.memberCount)
                    .setMaxMembers(guildBriefIndex.maxMembers)
                    .setAutoJoin(guildBriefIndex.autoJoin)
                    .setLeaderId(guildBriefIndex.leaderId)
                    .setLeaderName(guildBriefIndex.leaderName)
                    .setApplied(guildBriefIndex.guildId in myPendingApplyGuildIds)
                    .setSectorId(if (guildBriefIndex.sectorId > 0) guildBriefIndex.sectorId else 1)
                    .build(),
            )
        }
        return responseBuilder.build()
    }

    /*
     功能：校验会名和玩家归属，建立公会并将创建者登记为会长。
     */
    suspend fun handleGuildCreate(
        actor: GuildManagerActor,
        playerId: Long,
        request: GuildCreateReq,
    ): GuildCreateResp {
        // 1. 校验玩家尚未入会、会名长度合法且未重名
        val state = ensureState(actor)
        if (playerId in state.playerId2GuildIdMap) {
            return GuildCreateResp.newBuilder().setCode(ErrorCode.GuildAlreadyIn).build()
        }

        val name = request.name.trim()
        if (name.length !in GuildConfigModule.nameLength) {
            return GuildCreateResp.newBuilder().setCode(ErrorCode.GuildNameInvalid).build()
        }

        val normalizedGuildName = guildDetailManager.normalizeName(name)
        if (normalizedGuildName in state.guildName2GuildIdMap) {
            return GuildCreateResp.newBuilder().setCode(ErrorCode.GuildNameExists).build()
        }

        // 2. 分配公会 ID、抢占数据库唯一名称占位并持久化公会文档
        //生成个新的工会id
        val guildId = idService.newGuildId().long

        //请求插入这个工会名字的
        val insertedName = Db.dbGuildName.insert(DbGuildName(_id = normalizedGuildName, guildId = guildId))
        if (!insertedName) {
            return GuildCreateResp.newBuilder().setCode(ErrorCode.GuildNameExists).build()
        }

        val now = GameClock.now()
        val notice = request.notice.trim().take(200)
        val creatorBrief = centerPlayerService.getOrLoadBrief(playerId)
        val creatorSectorId = if (creatorBrief != null && creatorBrief.sectorId > 0) creatorBrief.sectorId else 1

        //工会db（按创建者所在区服绑定 sectorId 实现分服隔离）
        val dbGuild = DbGuild(
            _id = guildId,
            name = name,
            sectorId = creatorSectorId,
            notice = notice,
            maxMembers = GuildConfigModule.maxMembers,
            autoJoin = request.autoJoin,
            createdAt = now,
            members = mapOf(
                playerId to GuildMember(
                    playerId = playerId,
                    role = GuildRole.GuildRoleLeader.number,
                    joinedAt = now,
                ),
            ),
            applies = emptyMap(),
        )

        //插入工会
        if (!Db.dbGuild.insert(dbGuild)) {
            // 即使计数器被误恢复，也不能覆盖已有公会或占住本次申请的名称。
            Db.dbGuildName.delete(normalizedGuildName)
            logger.error { "创建公会时编号已存在，请检查全局序号: guildId=$guildId" }
            return GuildCreateResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }

        // 3. 更新全局内存索引并清理创建者在其他公会的待审申请
        val briefIndex = guildDetailManager.buildBriefIndex(dbGuild)
        state.guildId2GuildBriefIndexMap[guildId] = briefIndex
        state.guildName2GuildIdMap[normalizedGuildName] = guildId
        state.playerId2GuildIdMap[playerId] = guildId

        //移除下这个玩家申请记录
        val residualApplyGuildIds = state.playerId2PendingApplyGuildIdSetMap.remove(playerId)
        if (residualApplyGuildIds != null) {
            for (otherGuildId in residualApplyGuildIds) {
                guildActorManager.postGuildActorClearPendingApply(otherGuildId, playerId)
            }
        }

        // 4. 启动新公会 Actor、通知 Game 更新归属并返回完整公会详情
        //通知工会管理actor创建工会actor
        guildActorManager.postGuildActorInit(guildId)

        centerPlayerService.postGameGuildChanged(playerId, guildId, name)

        val guildDetail = guildDetailManager.buildDetail(dbGuild)
        logger.info { "创建公会成功: guildId=$guildId, name=$name, leader=$playerId" }
        return GuildCreateResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setGuild(guildDetail)
            .build()
    }


}
