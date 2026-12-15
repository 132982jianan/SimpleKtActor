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
import game.rpc.proto.ActorAnswer
import game.rpc.proto.GuildCommitJoinAnswer
import game.rpc.proto.GuildCommitJoinAsk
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
    ): ActorAnswer {
        val state = GuildManagerActorState()
        actor.state = state
        loadAllFromDb(state)
        return ActorAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：取得 Actor 的当前状态，首次投递时初始化状态。
     */
    private fun getOrCreateState(
        actor: GuildManagerActor,
        spawning: Boolean
    ): GuildManagerActorState {
        if (spawning || !actor.hasState()) {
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
        spawning: Boolean,
    ): GuildPlayerLookupAnswer {
        val state = getOrCreateState(actor, spawning)
        val guildId = state.playerId2GuildIdMap[request.playerId] ?: 0L
        val guildName = if (guildId != 0L) {
            state.guildId2GuildBriefIndexMap[guildId]?.name ?: ""
        } else {
            ""
        }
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
        spawning: Boolean,
    ): GuildRecordApplyAnswer {
        val state = getOrCreateState(actor, spawning)
        val code = if (request.playerId in state.playerId2GuildIdMap) {
            ErrorCode.GuildAlreadyIn
        } else if (request.guildId !in state.guildId2GuildBriefIndexMap) {
            ErrorCode.GuildNotFound
        } else {
            state.playerId2PendingApplyGuildIdSetMap.computeIfAbsent(request.playerId) { mutableSetOf() }.add(request.guildId)
            ErrorCode.ErrOk
        }
        return GuildRecordApplyAnswer.newBuilder().setCode(code).build()
    }

    /*
     功能：通过全局公会索引串行确认玩家归属，防止重复入会。
     */
    suspend fun handleGuildManagerCommitJoin(
        actor: GuildManagerActor,
        request: GuildCommitJoinAsk,
        spawning: Boolean,
    ): GuildCommitJoinAnswer {
        val state = getOrCreateState(actor, spawning)
        return handleCommitJoin(state, request.playerId, request.guildId)
    }

    /*
     功能：同步公会变更以更新全局公会索引。
     */
    suspend fun handleGuildManagerSyncIndex(
        actor: GuildManagerActor,
        request: GuildManagerSyncAsk,
        spawning: Boolean,
    ): GuildManagerSyncAnswer {
        val state = getOrCreateState(actor, spawning)
        handleSync(state, request)
        return GuildManagerSyncAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：通过 Protobuf 触发从 MongoDB 重建全局公会索引并拉起已有 GuildActor。
     */
    suspend fun callGuildManagerActorInitFromDatabase() {
        actorManagerService.callProto<GuildManagerActorId, GuildManagerInitAsk, ActorAnswer>(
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
        if (playerId in state.playerId2GuildIdMap) {
            return GuildCommitJoinAnswer.newBuilder().setCode(ErrorCode.GuildAlreadyIn).build()
        }
        val guildBriefIndex = state.guildId2GuildBriefIndexMap[guildId]
            ?: return GuildCommitJoinAnswer.newBuilder().setCode(ErrorCode.GuildNotFound).build()

        state.playerId2GuildIdMap[playerId] = guildId

        val residualApplyGuildIds = state.playerId2PendingApplyGuildIdSetMap.remove(playerId)
        if (residualApplyGuildIds != null) {
            for (otherGuildId in residualApplyGuildIds) {
                if (otherGuildId != guildId) {
                    guildActorManager.postGuildActorClearPendingApply(otherGuildId, playerId)
                }
            }
        }

        centerPlayerService.postGameGuildChanged(playerId, guildId, guildBriefIndex.name)
        return GuildCommitJoinAnswer.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：根据公会变更事件维护全局索引。
     */
    private suspend fun handleSync(state: GuildManagerActorState, req: GuildManagerSyncAsk) {
        when (req.event) {
            GuildSyncEventType.GuildSyncIndexUpdated -> {
                if (req.hasBrief()) {
                    state.guildId2GuildBriefIndexMap[req.guildId] = req.brief
                    state.guildName2GuildIdMap[guildDetailManager.normalizeName(req.brief.name)] = req.guildId
                }
            }

            GuildSyncEventType.GuildSyncMemberRemoved -> {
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
        state: GuildManagerActorState,
        playerId: Long,
        request: GuildListReq,
    ): GuildListResp {
        val keyword = request.keyword.trim().lowercase()
        val myPendingApplyGuildIds = state.playerId2PendingApplyGuildIdSetMap[playerId] ?: emptySet()
        val playerBrief = try {
            centerPlayerService.getOrLoadBrief(playerId)
        } catch (_: Exception) {
            null
        }
        val playerSectorId = if (playerBrief != null && playerBrief.sectorId > 0) playerBrief.sectorId else 1

        val filteredGuildBriefs = state.guildId2GuildBriefIndexMap.values.filter { brief ->
            val guildSector = if (brief.sectorId > 0) brief.sectorId else 1
            guildSector == playerSectorId &&
                (keyword.isEmpty() || brief.name.lowercase().contains(keyword) || brief.guildId.toString().contains(keyword))
        }.sortedByDescending { it.memberCount }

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
        state: GuildManagerActorState,
        playerId: Long,
        request: GuildCreateReq,
    ): GuildCreateResp {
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
