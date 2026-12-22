package game.center.modules.mobaroommgr.manager

import game.center.modules.mobaroommgr.actor.MobaRoomMgrActor
import game.center.modules.friend.FriendService
import game.center.modules.mobaroommgr.model.MobaCustomLobbyState
import game.center.modules.mobaroommgr.model.MobaCustomSeatEntry
import game.center.modules.mobaroommgr.actor.MobaRoomMgrActorId
import game.center.modules.mobaroommgr.actor.MobaRoomMgrActorState
import game.center.modules.player.CenterPlayerService
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.modules.chat.config.ChatConfigModule
import game.common.modules.id.IdService
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatMessage
import game.proto.ChatMessagePush
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.HeadProfile
import game.proto.MobaAiDifficulty
import game.proto.MobaCustomCreateResp
import game.proto.MobaCustomInvitePush
import game.proto.MobaCustomInviteResp
import game.proto.MobaCustomJoinResp
import game.proto.MobaCustomLeaveResp
import game.proto.MobaCustomLobbyInfo
import game.proto.MobaCustomLobbyPush
import game.proto.MobaCustomSettingAction
import game.proto.MobaCustomSettingResp
import game.proto.MobaCustomStartResp
import game.proto.MobaCustomSwitchSeatResp
import game.proto.MobaModeType
import game.rpc.proto.CenterMobaCustomChatHistoryAnswer
import game.rpc.proto.CenterMobaCustomChatHistoryAsk
import game.rpc.proto.CenterMobaCustomChatSendAnswer
import game.rpc.proto.CenterMobaCustomChatSendAsk
import game.rpc.proto.CenterMobaCustomCreateAnswer
import game.rpc.proto.CenterMobaCustomCreateAsk
import game.rpc.proto.CenterMobaCustomInviteAnswer
import game.rpc.proto.CenterMobaCustomInviteAsk
import game.rpc.proto.CenterMobaCustomJoinAnswer
import game.rpc.proto.CenterMobaCustomJoinAsk
import game.rpc.proto.CenterMobaCustomLeaveAnswer
import game.rpc.proto.CenterMobaCustomLeaveAsk
import game.rpc.proto.CenterMobaCustomSettingAnswer
import game.rpc.proto.CenterMobaCustomSettingAsk
import game.rpc.proto.CenterMobaCustomStartAnswer
import game.rpc.proto.CenterMobaCustomStartAsk
import game.rpc.proto.CenterMobaCustomSwitchSeatAnswer
import game.rpc.proto.CenterMobaCustomSwitchSeatAsk
import game.rpc.proto.GameMobaCustomLobbyLeftAsk
import game.rpc.proto.GameMobaInvitePushAsk
import game.rpc.proto.GameMobaMatchSuccessAsk
import game.rpc.proto.MobaRoomCreateAsk
import game.rpc.proto.MobaRoomSeatInitAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：好友约战备战厅生命周期管理器（建房、邀在线好友弹窗、自由切蓝红阵营、踢人改难度、聊天、下线移出及空位补 AI 启动对局）。
 */
object MobaCustomLobbyManager : IService {
    private const val INVITE_TTL_MS = 30_000L
    private val logger = KotlinLogging.logger {}

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    private val mobaRoomMgrActorManager: MobaRoomMgrActorManager
        get() = SingletonFactory.getInst(MobaRoomMgrActorManager::class.java)

    /*
     功能：向 MobaRoomMgrActor 投递创建好友约战备战厅请求。
     */
    suspend fun callCustomCreate(request: CenterMobaCustomCreateAsk): CenterMobaCustomCreateAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: CenterMobaCustomCreateAnswer.newBuilder()
                .setResponse(MobaCustomCreateResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
                .build()
    }

    /*
     功能：向 MobaRoomMgrActor 投递邀请在线好友请求。
     */
    suspend fun callCustomInvite(request: CenterMobaCustomInviteAsk): CenterMobaCustomInviteAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: CenterMobaCustomInviteAnswer.newBuilder()
                .setResponse(MobaCustomInviteResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
                .build()
    }

    /*
     功能：向 MobaRoomMgrActor 投递加入好友约战房请求。
     */
    suspend fun callCustomJoin(request: CenterMobaCustomJoinAsk): CenterMobaCustomJoinAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: CenterMobaCustomJoinAnswer.newBuilder()
                .setResponse(MobaCustomJoinResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
                .build()
    }

    /*
     功能：向 MobaRoomMgrActor 投递退出好友约战房请求。
     */
    suspend fun callCustomLeave(request: CenterMobaCustomLeaveAsk): CenterMobaCustomLeaveAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: CenterMobaCustomLeaveAnswer.newBuilder()
                .setResponse(MobaCustomLeaveResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
                .build()
    }

    /*
     功能：向 MobaRoomMgrActor 投递换边换座请求。
     */
    suspend fun callCustomSwitchSeat(request: CenterMobaCustomSwitchSeatAsk): CenterMobaCustomSwitchSeatAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: CenterMobaCustomSwitchSeatAnswer.newBuilder()
                .setResponse(MobaCustomSwitchSeatResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
                .build()
    }

    /*
     功能：向 MobaRoomMgrActor 投递房主调整约战设置请求。
     */
    suspend fun callCustomSetting(request: CenterMobaCustomSettingAsk): CenterMobaCustomSettingAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: CenterMobaCustomSettingAnswer.newBuilder()
                .setResponse(MobaCustomSettingResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
                .build()
    }

    /*
     功能：向 MobaRoomMgrActor 投递房主开战请求。
     */
    suspend fun callCustomStart(request: CenterMobaCustomStartAsk): CenterMobaCustomStartAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: CenterMobaCustomStartAnswer.newBuilder()
                .setResponse(MobaCustomStartResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
                .build()
    }

    /*
     功能：向 MobaRoomMgrActor 投递读取约战厅聊天历史请求。
     */
    suspend fun callCustomChatHistory(request: CenterMobaCustomChatHistoryAsk): CenterMobaCustomChatHistoryAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: CenterMobaCustomChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom).build())
                .build()
    }

    /*
     功能：向 MobaRoomMgrActor 投递发送约战厅全员聊天请求。
     */
    suspend fun callCustomChatSend(request: CenterMobaCustomChatSendAsk): CenterMobaCustomChatSendAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: CenterMobaCustomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
                .build()
    }

    // ==================== Actor 邮箱内部方法 ====================

    /*
     功能：在 MobaRoomMgrActor 邮箱内创建好友约战备战厅并让房主落座 0 号蓝方席位。
     */
    suspend fun handleCustomCreate(
        actor: MobaRoomMgrActor,
        request: CenterMobaCustomCreateAsk,
    ): CenterMobaCustomCreateAnswer {
        // 1. 校验房主不在本玩法及其他玩法的活跃房间或备战厅中
        val state = mobaRoomMgrActorManager.ensureState(actor)
        val ownerId = request.brief.playerId
        if (state.playerId2ActiveRoomIdMap.containsKey(ownerId) || state.playerId2CustomLobbyIdMap.containsKey(ownerId)) {
            return createAnswer(ErrorCode.MatchAlreadyInRoom, null)
        }
        if (mobaRoomMgrActorManager.isPlayerBusyInOtherGames(ownerId)) {
            return createAnswer(ErrorCode.MatchAlreadyInRoom, null)
        }

        // 2. 分配备战厅 ID、初始化大厅状态并安排房主落座 0 号蓝方席位
        val lobbyId = idService.newMobaRoomId()
        val difficulty = if (request.aiDifficulty == MobaAiDifficulty.MobaAiUnknown) {
            MobaAiDifficulty.MobaAiNormal
        } else {
            request.aiDifficulty
        }
        val lobbyState = MobaCustomLobbyState(
            lobbyId = lobbyId,
            ownerPlayerId = ownerId,
            aiDifficulty = difficulty,
        )
        lobbyState.seatIndex2EntryMap[0] = MobaCustomSeatEntry(
            seat = 0,
            playerId = ownerId,
            gameNodeId = NodeId(request.gameNodeId),
            brief = request.brief,
        )
        // 3. 登记大厅索引与玩家反向路由并返回初始快照
        state.customLobbyId2StateMap[lobbyId] = lobbyState
        state.playerId2CustomLobbyIdMap[ownerId] = lobbyId
        return createAnswer(ErrorCode.ErrOk, lobbyState.toProto())
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内校验好友关系、在线状态与五玩法空闲态后，向目标好友推送 30s 约战邀请弹窗。
     */
    suspend fun handleCustomInvite(
        actor: MobaRoomMgrActor,
        request: CenterMobaCustomInviteAsk,
    ): CenterMobaCustomInviteAnswer {
        // 1. 校验被邀目标参数、备战厅存在性与席位未满
        val state = mobaRoomMgrActorManager.ensureState(actor)
        val inviterId = request.inviterPlayerId
        val targetId = request.targetPlayerId
        if (targetId <= 0L || targetId == inviterId) {
            return inviteAnswer(ErrorCode.ErrInvalidParam)
        }
        val lobbyId = state.playerId2CustomLobbyIdMap[inviterId]
            ?: return inviteAnswer(ErrorCode.MobaCustomLobbyNotFound)
        val lobbyState = state.customLobbyId2StateMap[lobbyId]
            ?: return inviteAnswer(ErrorCode.MobaCustomLobbyNotFound)
        if (lobbyState.seatIndex2EntryMap.size >= 10) {
            return inviteAnswer(ErrorCode.MobaCustomLobbyFull)
        }

        // 2. 校验双方好友关系、目标在线状态与全玩法空闲状态
        // 校验确为好友关系
        val relationSnapshot = friendService.callFriendActorRelationSnapshot(inviterId)
        if (!relationSnapshot.friendIdsList.contains(targetId)) {
            return inviteAnswer(ErrorCode.FriendNotFriend)
        }

        // 校验目标好友在线且不在任何玩法中
        val targetGameNodeId = centerPlayerService.getOnlineGameNodeId(targetId)
            ?: return inviteAnswer(ErrorCode.MobaTargetOffline)
        if (
            state.playerId2ActiveRoomIdMap.containsKey(targetId) ||
            state.playerId2CustomLobbyIdMap.containsKey(targetId) ||
            mobaRoomMgrActorManager.isPlayerBusyInOtherGames(targetId)
        ) {
            return inviteAnswer(ErrorCode.MobaTargetBusy)
        }

        // 3. 构造带 30 秒有效期的约战邀请弹窗并推送至目标好友所在 Game 节点
        val inviterSeat = lobbyState.seatIndex2EntryMap.values.firstOrNull { it.playerId == inviterId }
            ?: return inviteAnswer(ErrorCode.MobaCustomLobbyNotFound)
        val inviterHead = if (inviterSeat.brief.hasHead()) {
            inviterSeat.brief.head
        } else {
            HeadProfile.newBuilder().setAvatarId(1).setFrameId(1).build()
        }
        val invitePush = MobaCustomInvitePush.newBuilder()
            .setLobbyId(lobbyId)
            .setInviterPlayerId(inviterId)
            .setInviterNickname(inviterSeat.brief.nickname)
            .setInviterHead(inviterHead)
            .setAiDifficulty(lobbyState.aiDifficulty)
            .setHumanCount(lobbyState.seatIndex2EntryMap.size)
            .setExpireAtMs(GameClock.nowMillis() + INVITE_TTL_MS)
            .build()

        Cluster.postGame(targetGameNodeId) { stub ->
            stub.pushMobaCustomInvite(
                GameMobaInvitePushAsk.newBuilder()
                    .setTargetPlayerId(targetId)
                    .setInvite(invitePush)
                    .build(),
            )
        }
        return inviteAnswer(ErrorCode.ErrOk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内受理好友加入约战房，分配首个空位并同步全房快照。
     */
    suspend fun handleCustomJoin(
        actor: MobaRoomMgrActor,
        request: CenterMobaCustomJoinAsk,
    ): CenterMobaCustomJoinAnswer {
        // 1. 校验玩家全玩法空闲态、目标备战厅存在且尚有空位
        val state = mobaRoomMgrActorManager.ensureState(actor)
        val playerId = request.brief.playerId
        if (state.playerId2ActiveRoomIdMap.containsKey(playerId) || state.playerId2CustomLobbyIdMap.containsKey(playerId)) {
            return joinAnswer(ErrorCode.MatchAlreadyInRoom, null)
        }
        if (mobaRoomMgrActorManager.isPlayerBusyInOtherGames(playerId)) {
            return joinAnswer(ErrorCode.MatchAlreadyInRoom, null)
        }
        val lobbyState = state.customLobbyId2StateMap[request.lobbyId]
            ?: return joinAnswer(ErrorCode.MobaCustomLobbyNotFound, null)
        val emptySeat = lobbyState.findFirstEmptySeat()
            ?: return joinAnswer(ErrorCode.MobaCustomLobbyFull, null)

        // 2. 分配首个空席位、登记玩家大厅路由并向厅内全员广播最新快照
        lobbyState.seatIndex2EntryMap[emptySeat] = MobaCustomSeatEntry(
            seat = emptySeat,
            playerId = playerId,
            gameNodeId = NodeId(request.gameNodeId),
            brief = request.brief,
        )
        state.playerId2CustomLobbyIdMap[playerId] = lobbyState.lobbyId
        broadcastLobbySnapshot(lobbyState, notice = "${request.brief.nickname} 加入了约战房")
        return joinAnswer(ErrorCode.ErrOk, lobbyState.toProto())
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内处理玩家退出约战房（或下线自动离房），房主退出时自动移交或空房解散。
     */
    fun handleCustomLeave(
        actor: MobaRoomMgrActor,
        request: CenterMobaCustomLeaveAsk,
    ): CenterMobaCustomLeaveAnswer {
        // 1. 移除玩家大厅反向映射与对应席位
        val state = mobaRoomMgrActorManager.ensureState(actor)
        val playerId = request.playerId
        val lobbyId = state.playerId2CustomLobbyIdMap.remove(playerId)
            ?: return CenterMobaCustomLeaveAnswer.newBuilder()
                .setResponse(MobaCustomLeaveResp.newBuilder().setCode(ErrorCode.ErrOk).build())
                .build()
        val lobbyState = state.customLobbyId2StateMap[lobbyId]
            ?: return CenterMobaCustomLeaveAnswer.newBuilder()
                .setResponse(MobaCustomLeaveResp.newBuilder().setCode(ErrorCode.ErrOk).build())
                .build()

        val seatIndex = lobbyState.findSeatByPlayerId(playerId)
        val removedEntry = if (seatIndex != null) lobbyState.seatIndex2EntryMap.remove(seatIndex) else null
        // 2. 空房时销毁大厅，否则在房主离开时顺延移交房主并广播更新
        if (lobbyState.seatIndex2EntryMap.isEmpty()) {
            state.customLobbyId2StateMap.remove(lobbyId)
        } else {
            if (lobbyState.ownerPlayerId == playerId) {
                val nextOwner = lobbyState.seatIndex2EntryMap.values.first()
                lobbyState.ownerPlayerId = nextOwner.playerId
            }
            val leftName = removedEntry?.brief?.nickname ?: playerId.toString()
            broadcastLobbySnapshot(lobbyState, notice = "$leftName 离开了约战房")
        }
        return CenterMobaCustomLeaveAnswer.newBuilder()
            .setResponse(MobaCustomLeaveResp.newBuilder().setCode(ErrorCode.ErrOk).build())
            .build()
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内处理成员自由切换蓝红阵营空位。
     */
    fun handleCustomSwitchSeat(
        actor: MobaRoomMgrActor,
        request: CenterMobaCustomSwitchSeatAsk,
    ): CenterMobaCustomSwitchSeatAnswer {
        // 1. 校验目标席位范围、玩家所在大厅以及目标席位是否空闲
        val state = mobaRoomMgrActorManager.ensureState(actor)
        val playerId = request.playerId
        val targetSeat = request.targetSeat
        if (targetSeat !in 0..9) {
            return switchSeatAnswer(ErrorCode.ErrInvalidParam)
        }
        val lobbyId = state.playerId2CustomLobbyIdMap[playerId]
            ?: return switchSeatAnswer(ErrorCode.MobaCustomLobbyNotFound)
        val lobbyState = state.customLobbyId2StateMap[lobbyId]
            ?: return switchSeatAnswer(ErrorCode.MobaCustomLobbyNotFound)
        val currentSeat = lobbyState.findSeatByPlayerId(playerId)
            ?: return switchSeatAnswer(ErrorCode.MobaCustomLobbyNotFound)
        if (currentSeat == targetSeat) {
            return switchSeatAnswer(ErrorCode.ErrOk)
        }
        if (lobbyState.seatIndex2EntryMap.containsKey(targetSeat)) {
            return switchSeatAnswer(ErrorCode.MobaSeatOccupied)
        }
        // 2. 迁移玩家席位记录并向厅内广播最新快照
        val oldEntry = lobbyState.seatIndex2EntryMap.remove(currentSeat)!!
        lobbyState.seatIndex2EntryMap[targetSeat] = oldEntry.copy(seat = targetSeat)
        broadcastLobbySnapshot(lobbyState, notice = "")
        return switchSeatAnswer(ErrorCode.ErrOk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内处理房主改 AI 难度、踢人或移交房主操作。
     */
    fun handleCustomSetting(
        actor: MobaRoomMgrActor,
        request: CenterMobaCustomSettingAsk,
    ): CenterMobaCustomSettingAnswer {
        // 1. 校验备战厅存在且操作者为当前房主
        val state = mobaRoomMgrActorManager.ensureState(actor)
        val ownerId = request.playerId
        val lobbyId = state.playerId2CustomLobbyIdMap[ownerId]
            ?: return settingAnswer(ErrorCode.MobaCustomLobbyNotFound)
        val lobbyState = state.customLobbyId2StateMap[lobbyId]
            ?: return settingAnswer(ErrorCode.MobaCustomLobbyNotFound)
        if (lobbyState.ownerPlayerId != ownerId) {
            return settingAnswer(ErrorCode.MobaNotLobbyOwner)
        }

        // 2. 按房主操作类型执行改 AI 难度、踢人离房或移交房主，并广播最新快照
        val req = request.request
        when (req.action) {
            MobaCustomSettingAction.MobaCustomActionSetDifficulty -> {
                if (req.aiDifficulty == MobaAiDifficulty.MobaAiUnknown) {
                    return settingAnswer(ErrorCode.ErrInvalidParam)
                }
                lobbyState.aiDifficulty = req.aiDifficulty
                broadcastLobbySnapshot(lobbyState, notice = "房主已调整补位 AI 难度")
            }
            MobaCustomSettingAction.MobaCustomActionKickPlayer -> {
                val targetId = req.targetPlayerId
                if (targetId <= 0L || targetId == ownerId) {
                    return settingAnswer(ErrorCode.ErrInvalidParam)
                }
                val targetSeat = lobbyState.findSeatByPlayerId(targetId)
                    ?: return settingAnswer(ErrorCode.ErrInvalidParam)
                val kickedEntry = lobbyState.seatIndex2EntryMap.remove(targetSeat)!!
                state.playerId2CustomLobbyIdMap.remove(targetId)
                notifyPlayerLobbyLeft(kickedEntry.gameNodeId, targetId, lobbyId, "你已被房主请出约战房")
                broadcastLobbySnapshot(lobbyState, notice = "${kickedEntry.brief.nickname} 被请出约战房")
            }
            MobaCustomSettingAction.MobaCustomActionTransferOwner -> {
                val targetId = req.targetPlayerId
                val targetSeat = lobbyState.findSeatByPlayerId(targetId)
                    ?: return settingAnswer(ErrorCode.ErrInvalidParam)
                val newOwner = lobbyState.seatIndex2EntryMap.getValue(targetSeat)
                lobbyState.ownerPlayerId = targetId
                broadcastLobbySnapshot(lobbyState, notice = "${newOwner.brief.nickname} 成为新房主")
            }
            else -> {
                return settingAnswer(ErrorCode.ErrInvalidParam)
            }
        }
        return settingAnswer(ErrorCode.ErrOk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内处理房主启动好友约战（空位自动补 AI 并创建纯内存 MobaRoomActor）。
     */
    suspend fun handleCustomStart(
        actor: MobaRoomMgrActor,
        request: CenterMobaCustomStartAsk,
    ): CenterMobaCustomStartAnswer {
        // 1. 校验房主身份并轮询选定可用 Room 节点
        val state = mobaRoomMgrActorManager.ensureState(actor)
        val ownerId = request.playerId
        val lobbyId = state.playerId2CustomLobbyIdMap[ownerId]
            ?: return startAnswer(ErrorCode.MobaCustomLobbyNotFound, 0L, 0)
        val lobbyState = state.customLobbyId2StateMap[lobbyId]
            ?: return startAnswer(ErrorCode.MobaCustomLobbyNotFound, 0L, 0)
        if (lobbyState.ownerPlayerId != ownerId) {
            return startAnswer(ErrorCode.MobaNotLobbyOwner, 0L, 0)
        }

        val roomNode = NacosServiceDiscovery.chooseRoundRobin(NodeKind.room)
            ?: return startAnswer(ErrorCode.ErrServerBusy, 0L, 0)

        // 2. 生成房间与回放 ID，按 0..9 席位组装真人与空位补齐的 AI 初始化列表
        val roomId = idService.newMobaRoomId()
        val replayId = idService.newMobaReplayId()
        val seatInitList = ArrayList<MobaRoomSeatInitAsk>(10)
        val humanEntries = ArrayList<MobaCustomSeatEntry>()

        for (seatIndex in 0..9) {
            val team = if (seatIndex < 5) 1 else 2
            val roleSlot = (seatIndex % 5) + 1
            val humanEntry = lobbyState.seatIndex2EntryMap[seatIndex]
            if (humanEntry != null) {
                humanEntries.add(humanEntry)
                seatInitList.add(
                    MobaRoomSeatInitAsk.newBuilder()
                        .setSeat(seatIndex)
                        .setTeam(team)
                        .setRoleSlot(roleSlot)
                        .setIsBot(false)
                        .setGameNodeId(humanEntry.gameNodeId.id)
                        .setBrief(humanEntry.brief)
                        .build(),
                )
            } else {
                seatInitList.add(mobaRoomMgrActorManager.buildBotSeatInit(seatIndex, team, roleSlot))
            }
        }

        // 3. 调用 Room 节点创建好友约战对局
        val createResp = Cluster.callMobaRoom(roomNode.nodeId) { stub ->
            stub.createMobaRoom(
                MobaRoomCreateAsk.newBuilder()
                    .setRoomId(roomId)
                    .setReplayId(replayId)
                    .setModeType(MobaModeType.MobaModeCustom)
                    .setAiDifficulty(lobbyState.aiDifficulty)
                    .addAllSeats(seatInitList)
                    .build(),
            )
        }
        if (createResp == null || !createResp.ok) {
            logger.warn { "好友约战创建 MobaRoom 失败: lobbyId=$lobbyId, msg=${createResp?.message}" }
            return startAnswer(ErrorCode.ErrServerBusy, 0L, 0)
        }

        // 4. 销毁备战厅、升级为正式活跃房间路由并通知全体真人切入盲选阶段
        // 销毁备战厅并升级为正式对局路由
        state.customLobbyId2StateMap.remove(lobbyId)
        val humanPlayerIds = humanEntries.mapTo(LinkedHashSet()) { it.playerId }
        for (humanId in humanPlayerIds) {
            state.playerId2CustomLobbyIdMap.remove(humanId)
        }
        mobaRoomMgrActorManager.registerActiveRoom(
            state = state,
            roomId = roomId,
            roomNodeId = roomNode.nodeId,
            modeType = MobaModeType.MobaModeCustom.number,
            humanPlayerIds = humanPlayerIds,
        )

        // 逐个通知所有真人绑定 Room 并切入 25s 盲选
        for (entry in humanEntries) {
            val team = if (entry.seat < 5) 1 else 2
            Cluster.callGame(entry.gameNodeId) { stub ->
                stub.notifyMobaMatchSuccess(
                    GameMobaMatchSuccessAsk.newBuilder()
                        .setPlayerId(entry.playerId)
                        .setRoomId(roomId)
                        .setRoomNodeId(roomNode.nodeId.id)
                        .setModeType(MobaModeType.MobaModeCustom)
                        .setMySeat(entry.seat)
                        .setMyTeam(team)
                        .build(),
                )
            }
        }
        return startAnswer(ErrorCode.ErrOk, roomId, roomNode.nodeId.id)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内读取约战备战厅近期聊天历史。
     */
    fun handleCustomChatHistory(
        actor: MobaRoomMgrActor,
        request: CenterMobaCustomChatHistoryAsk,
    ): CenterMobaCustomChatHistoryAnswer {
        // 1. 定位玩家当前所在的约战备战厅
        val state = mobaRoomMgrActorManager.ensureState(actor)
        val lobbyId = state.playerId2CustomLobbyIdMap[request.playerId]
            ?: return CenterMobaCustomChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom).build())
                .build()
        val lobbyState = state.customLobbyId2StateMap[lobbyId]
            ?: return CenterMobaCustomChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom).build())
                .build()
        // 2. 返回该备战厅缓存的全部近期房间聊天记录
        return CenterMobaCustomChatHistoryAnswer.newBuilder()
            .setResponse(
                ChatHistoryResp.newBuilder()
                    .setCode(ErrorCode.ErrOk)
                    .setChannel(ChatChannel.ChatRoom)
                    .setTargetId(lobbyId)
                    .addAllMessages(lobbyState.chatList)
                    .build(),
            )
            .build()
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内发送约战备战厅聊天并推送给厅内全体成员。
     */
    fun handleCustomChatSend(
        actor: MobaRoomMgrActor,
        request: CenterMobaCustomChatSendAsk,
    ): CenterMobaCustomChatSendAnswer {
        // 1. 校验发送者处于有效备战厅内且聊天内容非空未超长
        val state = mobaRoomMgrActorManager.ensureState(actor)
        val lobbyId = state.playerId2CustomLobbyIdMap[request.playerId]
            ?: return CenterMobaCustomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
                .build()
        val lobbyState = state.customLobbyId2StateMap[lobbyId]
            ?: return CenterMobaCustomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
                .build()
        val seatIndex = lobbyState.findSeatByPlayerId(request.playerId)
            ?: return CenterMobaCustomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
                .build()
        val sender = lobbyState.seatIndex2EntryMap.getValue(seatIndex)

        val trimmed = request.request.content.trim()
        if (trimmed.isEmpty()) {
            return CenterMobaCustomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatEmptyContent).build())
                .build()
        }
        val maxLen = ChatConfigModule.chatMaxContentLen.coerceAtLeast(1)
        if (trimmed.length > maxLen) {
            return CenterMobaCustomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatTooLong).build())
                .build()
        }

        // 2. 构造房间聊天消息并按上限写入备战厅环形历史队列
        val chatMessage = ChatMessage.newBuilder()
            .setMsgUid(idService.newChatId())
            .setChannel(ChatChannel.ChatRoom)
            .setSenderId(sender.playerId)
            .setSenderName(sender.brief.nickname)
            .setTargetId(lobbyId)
            .setContent(trimmed)
            .setTimestamp(GameClock.nowMillis())
            .build()
        lobbyState.chatList.addLast(chatMessage)
        val maxLimit = ChatConfigModule.chatHistoryLimit.coerceAtLeast(1)
        while (lobbyState.chatList.size > maxLimit) {
            lobbyState.chatList.removeFirst()
        }

        // 3. 向备战厅内全体成员广播推送聊天消息
        val pushMsg = ChatMessagePush.newBuilder().setMessage(chatMessage).build()
        for (entry in lobbyState.seatIndex2EntryMap.values) {
            centerPlayerService.postGamePushToPlayer(entry.playerId, pushMsg)
        }
        return CenterMobaCustomChatSendAnswer.newBuilder()
            .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build())
            .build()
    }

    private fun broadcastLobbySnapshot(lobbyState: MobaCustomLobbyState, notice: String) {
        val push = MobaCustomLobbyPush.newBuilder()
            .setLobby(lobbyState.toProto())
            .setDisbanded(false)
            .setNotice(notice)
            .build()
        for (entry in lobbyState.seatIndex2EntryMap.values) {
            centerPlayerService.postGamePushToPlayer(entry.playerId, push)
        }
    }

    private fun notifyPlayerLobbyLeft(
        gameNodeId: NodeId,
        playerId: Long,
        lobbyId: Long,
        notice: String,
    ) {
        // 1. 异步通知玩家所在 Game 节点其已离开约战备战厅及提示原因
        Cluster.postGame(gameNodeId) { stub ->
            stub.notifyMobaCustomLobbyLeft(
                GameMobaCustomLobbyLeftAsk.newBuilder()
                    .setPlayerId(playerId)
                    .setLobbyId(lobbyId)
                    .setNotice(notice)
                    .build(),
            )
        }
    }

    private fun createAnswer(code: ErrorCode, lobby: MobaCustomLobbyInfo?): CenterMobaCustomCreateAnswer {
        val respBuilder = MobaCustomCreateResp.newBuilder().setCode(code)
        if (lobby != null) {
            respBuilder.setLobby(lobby)
        }
        return CenterMobaCustomCreateAnswer.newBuilder().setResponse(respBuilder.build()).build()
    }

    private fun inviteAnswer(code: ErrorCode): CenterMobaCustomInviteAnswer {
        return CenterMobaCustomInviteAnswer.newBuilder()
            .setResponse(MobaCustomInviteResp.newBuilder().setCode(code).build())
            .build()
    }

    private fun joinAnswer(code: ErrorCode, lobby: MobaCustomLobbyInfo?): CenterMobaCustomJoinAnswer {
        val respBuilder = MobaCustomJoinResp.newBuilder().setCode(code)
        if (lobby != null) {
            respBuilder.setLobby(lobby)
        }
        return CenterMobaCustomJoinAnswer.newBuilder().setResponse(respBuilder.build()).build()
    }

    private fun switchSeatAnswer(code: ErrorCode): CenterMobaCustomSwitchSeatAnswer {
        return CenterMobaCustomSwitchSeatAnswer.newBuilder()
            .setResponse(MobaCustomSwitchSeatResp.newBuilder().setCode(code).build())
            .build()
    }

    private fun settingAnswer(code: ErrorCode): CenterMobaCustomSettingAnswer {
        return CenterMobaCustomSettingAnswer.newBuilder()
            .setResponse(MobaCustomSettingResp.newBuilder().setCode(code).build())
            .build()
    }

    private fun startAnswer(code: ErrorCode, roomId: Long, roomNodeId: Int): CenterMobaCustomStartAnswer {
        return CenterMobaCustomStartAnswer.newBuilder()
            .setResponse(
                MobaCustomStartResp.newBuilder()
                    .setCode(code)
                    .setRoomId(roomId)
                    .build(),
            )
            .setRoomNodeId(roomNodeId)
            .build()
    }
}
