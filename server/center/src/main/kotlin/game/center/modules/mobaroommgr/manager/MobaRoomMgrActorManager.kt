package game.center.modules.mobaroommgr.manager

import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.fishroommgr.FishRoomRouteService
import game.center.modules.gomokuroommgr.GomokuRoomRouteService
import game.center.modules.mjroommgr.MjRoomRouteService
import game.center.modules.mobaroommgr.model.MobaRoomMgrActorId
import game.center.modules.mobaroommgr.model.MobaRoomMgrActorState
import game.center.modules.mobaroommgr.model.MobaRoomRouteInfo
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.modules.id.IdService
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.proto.HeadProfile
import game.proto.MobaAiDifficulty
import game.proto.MobaModeType
import game.proto.PlayerBrief
import game.rpc.proto.CenterMobaRoomFinishedAnswer
import game.rpc.proto.CenterMobaRoomFinishedAsk
import game.rpc.proto.CenterMobaStartBotAnswer
import game.rpc.proto.CenterMobaStartBotAsk
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.FishRoomMgrQueryPlayerAsk
import game.rpc.proto.GameMobaMatchSuccessAsk
import game.rpc.proto.GomokuRoomMgrQueryPlayerAsk
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import game.rpc.proto.MobaRoomCreateAsk
import game.rpc.proto.MobaRoomMgrQueryPlayerAnswer
import game.rpc.proto.MobaRoomMgrQueryPlayerAsk
import game.rpc.proto.MobaRoomMgrRegisterAnswer
import game.rpc.proto.MobaRoomMgrRegisterAsk
import game.rpc.proto.MobaRoomSeatInitAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：MobaRoomMgrActor 路由索引、快速人机秒建房分发与五玩法单向只读互斥校验管理器。
 */
object MobaRoomMgrActorManager : IService {
    private val logger = KotlinLogging.logger {}

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val gomokuRoomRouteService: GomokuRoomRouteService
        get() = SingletonFactory.getInst(GomokuRoomRouteService::class.java)

    private val ddzRoomRouteService: DdzRoomRouteService
        get() = SingletonFactory.getInst(DdzRoomRouteService::class.java)

    private val mjRoomRouteService: MjRoomRouteService
        get() = SingletonFactory.getInst(MjRoomRouteService::class.java)

    private val fishRoomRouteService: FishRoomRouteService
        get() = SingletonFactory.getInst(FishRoomRouteService::class.java)

    fun getOrCreateState(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        spawning: Boolean,
    ): MobaRoomMgrActorState {
        if (spawning || !actor.hasState()) {
            actor.state = MobaRoomMgrActorState()
        }
        return actor.state
    }

    /*
     功能：单向只读校验指定玩家是否正处于其他 4 款玩法的对局房间中。
     */
    suspend fun isPlayerBusyInOtherGames(playerId: Long): Boolean {
        val gomokuRoom = gomokuRoomRouteService.callGomokuRoomMgrActorQueryPlayerRoom(
            GomokuRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (gomokuRoom.inRoom) {
            return true
        }
        val ddzRoom = ddzRoomRouteService.callDdzRoomMgrActorQueryPlayerRoom(
            DdzRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (ddzRoom.inRoom) {
            return true
        }
        val mjRoom = mjRoomRouteService.callMjRoomMgrActorQueryPlayerRoom(
            MjRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (mjRoom.inRoom) {
            return true
        }
        val fishRoom = fishRoomRouteService.callFishRoomMgrActorQueryPlayerRoom(
            FishRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        return fishRoom.inRoom
    }

    /*
     功能：向 MobaRoomMgrActor 登记新建英雄峡谷对局路由。
     */
    suspend fun callRegisterRoom(request: MobaRoomMgrRegisterAsk): MobaRoomMgrRegisterAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: MobaRoomMgrRegisterAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：查询玩家当前是否处于英雄峡谷活跃房间或好友约战备战厅。
     */
    suspend fun callQueryPlayerRoom(request: MobaRoomMgrQueryPlayerAsk): MobaRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: MobaRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }

    /*
     功能：受理 Room 通知英雄峡谷对局结束，注销玩家路由。
     */
    suspend fun callRoomFinished(request: CenterMobaRoomFinishedAsk): CenterMobaRoomFinishedAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: CenterMobaRoomFinishedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：开启快速人机 1v9 对局（1 真人 + 4 友方 AI vs 5 敌方 AI）。
     */
    suspend fun callStartBotGame(request: CenterMobaStartBotAsk): CenterMobaStartBotAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, request)
            ?: CenterMobaStartBotAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    // ==================== Actor 邮箱内部方法 ====================

    /*
     功能：在 MobaRoomMgrActor 邮箱内登记进行中的对局路由。
     */
    fun handleRegisterRoom(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: MobaRoomMgrRegisterAsk,
        spawning: Boolean,
    ): MobaRoomMgrRegisterAnswer {
        val state = getOrCreateState(actor, spawning)
        registerActiveRoom(
            state = state,
            roomId = request.roomId,
            roomNodeId = NodeId(request.roomNodeId),
            modeType = request.modeType,
            humanPlayerIds = request.playerIdsList.toSet(),
        )
        return MobaRoomMgrRegisterAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内直接登记活跃对局路由。
     */
    fun registerActiveRoom(
        state: MobaRoomMgrActorState,
        roomId: Long,
        roomNodeId: NodeId,
        modeType: Int,
        humanPlayerIds: Set<Long>,
    ) {
        val routeInfo = MobaRoomRouteInfo(
            roomId = roomId,
            roomNodeId = roomNodeId,
            modeType = modeType,
            humanPlayerIds = humanPlayerIds,
        )
        state.activeRoomId2RouteMap[roomId] = routeInfo
        for (playerId in humanPlayerIds) {
            state.playerId2ActiveRoomIdMap[playerId] = roomId
        }
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内查询玩家当前活跃对局或约战备战厅路由。
     */
    fun handleQueryPlayerRoom(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: MobaRoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): MobaRoomMgrQueryPlayerAnswer {
        val state = getOrCreateState(actor, spawning)
        val activeRoomId = state.playerId2ActiveRoomIdMap[request.playerId]
        if (activeRoomId != null) {
            val routeInfo = state.activeRoomId2RouteMap[activeRoomId]
            if (routeInfo != null) {
                return MobaRoomMgrQueryPlayerAnswer.newBuilder()
                    .setInRoom(true)
                    .setInCustomLobby(false)
                    .setRoomId(routeInfo.roomId)
                    .setRoomNodeId(routeInfo.roomNodeId.id)
                    .build()
            }
            state.playerId2ActiveRoomIdMap.remove(request.playerId)
        }
        val lobbyId = state.playerId2CustomLobbyIdMap[request.playerId]
        if (lobbyId != null && state.customLobbyId2StateMap.containsKey(lobbyId)) {
            return MobaRoomMgrQueryPlayerAnswer.newBuilder()
                .setInRoom(false)
                .setInCustomLobby(true)
                .setRoomId(lobbyId)
                .setRoomNodeId(0)
                .build()
        }
        return MobaRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内注销已结束对局的玩家路由索引。
     */
    fun handleRoomFinished(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaRoomFinishedAsk,
        spawning: Boolean,
    ): CenterMobaRoomFinishedAnswer {
        val state = getOrCreateState(actor, spawning)
        val removedRoute = state.activeRoomId2RouteMap.remove(request.roomId)
        val targetPlayerIds = LinkedHashSet<Long>()
        if (removedRoute != null) {
            targetPlayerIds.addAll(removedRoute.humanPlayerIds)
        }
        targetPlayerIds.addAll(request.playerIdsList)
        for (playerId in targetPlayerIds) {
            if (state.playerId2ActiveRoomIdMap[playerId] == request.roomId) {
                state.playerId2ActiveRoomIdMap.remove(playerId)
            }
        }
        return CenterMobaRoomFinishedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内执行快速人机 1v9 秒建房，选 Room 节点创建 MobaRoomActor 并推送开局。
     */
    suspend fun handleStartBotGame(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaStartBotAsk,
        spawning: Boolean,
    ): CenterMobaStartBotAnswer {
        val state = getOrCreateState(actor, spawning)
        val playerId = request.brief.playerId
        if (state.playerId2ActiveRoomIdMap.containsKey(playerId) || state.playerId2CustomLobbyIdMap.containsKey(playerId)) {
            return CenterMobaStartBotAnswer.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build()
        }
        if (isPlayerBusyInOtherGames(playerId)) {
            return CenterMobaStartBotAnswer.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build()
        }

        val roomNode = NacosServiceDiscovery.chooseRoundRobin(NodeKind.room)
            ?: return CenterMobaStartBotAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()

        val roomId = idService.newMobaRoomId()
        val replayId = idService.newMobaReplayId()
        val difficulty = if (request.aiDifficulty == MobaAiDifficulty.MobaAiUnknown) {
            MobaAiDifficulty.MobaAiNormal
        } else {
            request.aiDifficulty
        }

        val seats = build1v9BotSeats(request.brief, request.gameNodeId)
        val createResp = Cluster.callMobaRoom(roomNode.nodeId) { stub ->
            stub.createMobaRoom(
                MobaRoomCreateAsk.newBuilder()
                    .setRoomId(roomId)
                    .setReplayId(replayId)
                    .setModeType(MobaModeType.MobaModeBot)
                    .setAiDifficulty(difficulty)
                    .addAllSeats(seats)
                    .build(),
            )
        }
        if (createResp == null || !createResp.ok) {
            logger.warn { "快速人机创建 MobaRoom 失败: playerId=$playerId, msg=${createResp?.message}" }
            return CenterMobaStartBotAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }

        registerActiveRoom(
            state = state,
            roomId = roomId,
            roomNodeId = roomNode.nodeId,
            modeType = MobaModeType.MobaModeBot.number,
            humanPlayerIds = setOf(playerId),
        )

        Cluster.callGame(NodeId(request.gameNodeId)) { stub ->
            stub.notifyMobaMatchSuccess(
                GameMobaMatchSuccessAsk.newBuilder()
                    .setPlayerId(playerId)
                    .setRoomId(roomId)
                    .setRoomNodeId(roomNode.nodeId.id)
                    .setModeType(MobaModeType.MobaModeBot)
                    .setMySeat(0)
                    .setMyTeam(1)
                    .build(),
            )
        }

        return CenterMobaStartBotAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRoomId(roomId)
            .setRoomNodeId(roomNode.nodeId.id)
            .build()
    }

    /*
     功能：构造一个 AI 机器人的默认席位初始化信息。
     */
    fun buildBotSeatInit(seat: Int, team: Int, roleSlot: Int): MobaRoomSeatInitAsk {
        val roleTitle = when (roleSlot) {
            1 -> "上单"
            2 -> "打野"
            3 -> "中单"
            4 -> "射手"
            else -> "辅助"
        }
        val teamPrefix = if (team == 1) "蓝翼AI" else "赤焰AI"
        val botBrief = PlayerBrief.newBuilder()
            .setPlayerId(0L)
            .setNickname("$teamPrefix·$roleTitle")
            .setHead(HeadProfile.newBuilder().setAvatarId((seat % 6) + 1).setFrameId(1).build())
            .build()
        return MobaRoomSeatInitAsk.newBuilder()
            .setSeat(seat)
            .setTeam(team)
            .setRoleSlot(roleSlot)
            .setIsBot(true)
            .setGameNodeId(0)
            .setBrief(botBrief)
            .build()
    }

    private fun build1v9BotSeats(humanBrief: PlayerBrief, gameNodeId: Int): List<MobaRoomSeatInitAsk> {
        val seatList = ArrayList<MobaRoomSeatInitAsk>(10)
        seatList.add(
            MobaRoomSeatInitAsk.newBuilder()
                .setSeat(0)
                .setTeam(1)
                .setRoleSlot(1)
                .setIsBot(false)
                .setGameNodeId(gameNodeId)
                .setBrief(humanBrief)
                .build(),
        )
        for (seatIndex in 1..9) {
            val team = if (seatIndex < 5) 1 else 2
            val roleSlot = (seatIndex % 5) + 1
            seatList.add(buildBotSeatInit(seatIndex, team, roleSlot))
        }
        return seatList
    }
}
