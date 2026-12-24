package game.center.modules.mobaroommgr.manager

import game.center.modules.mobaroommgr.actor.MobaRoomMgrActor
import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.fishroommgr.FishRoomRouteService
import game.center.modules.gomokuroommgr.GomokuRoomRouteService
import game.center.modules.mjroommgr.MjRoomRouteService
import game.center.modules.mobaroommgr.actor.MobaRoomMgrActorId
import game.center.modules.mobaroommgr.actor.MobaRoomMgrActorState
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

    /*
     功能：确保 MobaRoomMgrActor 已初始化状态并返回其状态对象。
     */
    fun ensureState(mobaRoomMgrActor: MobaRoomMgrActor): MobaRoomMgrActorState {
        if (!mobaRoomMgrActor.hasState()) {
            mobaRoomMgrActor.state = MobaRoomMgrActorState()
        }
        return mobaRoomMgrActor.state
    }

    /*
     功能：单向只读校验指定玩家是否正处于其他 4 款玩法的对局房间中。
     */
    suspend fun isPlayerBusyInOtherGames(playerId: Long): Boolean {
        // 1. 依次检查五子棋与斗地主房间占用状态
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
        // 2. 依次检查麻将与捕鱼房间占用状态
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
    suspend fun callRegisterRoom(mobaRoomMgrRegisterAsk: MobaRoomMgrRegisterAsk): MobaRoomMgrRegisterAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, mobaRoomMgrRegisterAsk)
            ?: MobaRoomMgrRegisterAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：查询玩家当前是否处于英雄峡谷活跃房间或好友约战备战厅。
     */
    suspend fun callQueryPlayerRoom(mobaRoomMgrQueryPlayerAsk: MobaRoomMgrQueryPlayerAsk): MobaRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, mobaRoomMgrQueryPlayerAsk)
            ?: MobaRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }

    /*
     功能：受理 Room 通知英雄峡谷对局结束，注销玩家路由。
     */
    suspend fun callRoomFinished(centerMobaRoomFinishedAsk: CenterMobaRoomFinishedAsk): CenterMobaRoomFinishedAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, centerMobaRoomFinishedAsk)
            ?: CenterMobaRoomFinishedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：开启快速人机 1v9 对局（1 真人 + 4 友方 AI vs 5 敌方 AI）。
     */
    suspend fun callStartBotGame(centerMobaStartBotAsk: CenterMobaStartBotAsk): CenterMobaStartBotAnswer {
        return actorManagerService.callProto(MobaRoomMgrActorId, centerMobaStartBotAsk)
            ?: CenterMobaStartBotAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    // ==================== Actor 邮箱内部方法 ====================

    /*
     功能：在 MobaRoomMgrActor 邮箱内登记进行中的对局路由。
     */
    fun handleRegisterRoom(
        mobaRoomMgrActor: MobaRoomMgrActor,
        mobaRoomMgrRegisterAsk: MobaRoomMgrRegisterAsk,
    ): MobaRoomMgrRegisterAnswer {
        // 1. 确保状态就绪并将新建对局写入活跃房间路由索引
        val mobaRoomMgrActorState = ensureState(mobaRoomMgrActor)
        registerActiveRoom(
            mobaRoomMgrActorState = mobaRoomMgrActorState,
            roomId = mobaRoomMgrRegisterAsk.roomId,
            roomNodeId = NodeId(mobaRoomMgrRegisterAsk.roomNodeId),
            modeType = mobaRoomMgrRegisterAsk.modeType,
            humanPlayerIds = mobaRoomMgrRegisterAsk.playerIdsList.toSet(),
        )
        return MobaRoomMgrRegisterAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内直接登记活跃对局路由。
     */
    fun registerActiveRoom(
        mobaRoomMgrActorState: MobaRoomMgrActorState,
        roomId: Long,
        roomNodeId: NodeId,
        modeType: Int,
        humanPlayerIds: Set<Long>,
    ) {
        // 1. 构建并写入 MOBA 活跃房间路由记录
        val routeInfo = MobaRoomRouteInfo(
            roomId = roomId,
            roomNodeId = roomNodeId,
            modeType = modeType,
            humanPlayerIds = humanPlayerIds,
        )
        mobaRoomMgrActorState.activeRoomId2RouteMap[roomId] = routeInfo
        // 2. 为所有参战真人建立玩家到房间的反向索引
        for (playerId in humanPlayerIds) {
            mobaRoomMgrActorState.playerId2ActiveRoomIdMap[playerId] = roomId
        }
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内查询玩家当前活跃对局或约战备战厅路由。
     */
    fun handleQueryPlayerRoom(
        mobaRoomMgrActor: MobaRoomMgrActor,
        mobaRoomMgrQueryPlayerAsk: MobaRoomMgrQueryPlayerAsk,
    ): MobaRoomMgrQueryPlayerAnswer {
        // 1. 优先查询玩家是否处于进行中的 MOBA 活跃对局，若映射失效则顺手清理
        val mobaRoomMgrActorState = ensureState(mobaRoomMgrActor)
        val activeRoomId = mobaRoomMgrActorState.playerId2ActiveRoomIdMap[mobaRoomMgrQueryPlayerAsk.playerId]
        if (activeRoomId != null) {
            val routeInfo = mobaRoomMgrActorState.activeRoomId2RouteMap[activeRoomId]
            if (routeInfo != null) {
                return MobaRoomMgrQueryPlayerAnswer.newBuilder()
                    .setInRoom(true)
                    .setInCustomLobby(false)
                    .setRoomId(routeInfo.roomId)
                    .setRoomNodeId(routeInfo.roomNodeId.id)
                    .build()
            }
            mobaRoomMgrActorState.playerId2ActiveRoomIdMap.remove(mobaRoomMgrQueryPlayerAsk.playerId)
        }
        // 2. 次级查询玩家是否处于好友约战备战厅，否则返回空闲状态
        val lobbyId = mobaRoomMgrActorState.playerId2CustomLobbyIdMap[mobaRoomMgrQueryPlayerAsk.playerId]
        if (lobbyId != null && mobaRoomMgrActorState.customLobbyId2StateMap.containsKey(lobbyId)) {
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
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaRoomFinishedAsk: CenterMobaRoomFinishedAsk,
    ): CenterMobaRoomFinishedAnswer {
        // 1. 移除活跃房间路由并汇总需要解绑的所有参战玩家 ID
        val mobaRoomMgrActorState = ensureState(mobaRoomMgrActor)
        val removedRoute = mobaRoomMgrActorState.activeRoomId2RouteMap.remove(centerMobaRoomFinishedAsk.roomId)
        val targetPlayerIds = LinkedHashSet<Long>()
        if (removedRoute != null) {
            targetPlayerIds.addAll(removedRoute.humanPlayerIds)
        }
        targetPlayerIds.addAll(centerMobaRoomFinishedAsk.playerIdsList)
        // 2. 按房间号匹配清理玩家反向路由映射
        for (playerId in targetPlayerIds) {
            if (mobaRoomMgrActorState.playerId2ActiveRoomIdMap[playerId] == centerMobaRoomFinishedAsk.roomId) {
                mobaRoomMgrActorState.playerId2ActiveRoomIdMap.remove(playerId)
            }
        }
        return CenterMobaRoomFinishedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内执行快速人机 1v9 秒建房，选 Room 节点创建 MobaRoomActor 并推送开局。
     */
    suspend fun handleStartBotGame(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaStartBotAsk: CenterMobaStartBotAsk,
    ): CenterMobaStartBotAnswer {
        // 1. 校验玩家全玩法空闲状态并轮询选定可用 Room 节点
        val mobaRoomMgrActorState = ensureState(mobaRoomMgrActor)
        val playerId = centerMobaStartBotAsk.brief.playerId
        if (mobaRoomMgrActorState.playerId2ActiveRoomIdMap.containsKey(playerId) ||
            mobaRoomMgrActorState.playerId2CustomLobbyIdMap.containsKey(playerId)
        ) {
            return CenterMobaStartBotAnswer.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build()
        }
        if (isPlayerBusyInOtherGames(playerId)) {
            return CenterMobaStartBotAnswer.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build()
        }

        val roomNode = NacosServiceDiscovery.chooseRoundRobin(NodeKind.room)
            ?: return CenterMobaStartBotAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()

        // 2. 分配房间与回放 ID，构造 1v9 人机席位并调用 Room 节点建房
        val roomId = idService.newMobaRoomId()
        val replayId = idService.newMobaReplayId()
        val difficulty = if (centerMobaStartBotAsk.aiDifficulty == MobaAiDifficulty.MobaAiUnknown) {
            MobaAiDifficulty.MobaAiNormal
        } else {
            centerMobaStartBotAsk.aiDifficulty
        }

        val seats = build1v9BotSeats(centerMobaStartBotAsk.brief, centerMobaStartBotAsk.gameNodeId)
        val mobaRoomCreateAnswer = Cluster.callMobaRoom(roomNode.nodeId) { stub ->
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
        if (mobaRoomCreateAnswer == null || !mobaRoomCreateAnswer.ok) {
            logger.warn { "快速人机创建 MobaRoom 失败: playerId=$playerId, msg=${mobaRoomCreateAnswer?.message}" }
            return CenterMobaStartBotAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }

        // 3. 登记活跃房间路由并通知玩家所在 Game 节点切入对局
        registerActiveRoom(
            mobaRoomMgrActorState = mobaRoomMgrActorState,
            roomId = roomId,
            roomNodeId = roomNode.nodeId,
            modeType = MobaModeType.MobaModeBot.number,
            humanPlayerIds = setOf(playerId),
        )

        Cluster.postGame(NodeId(centerMobaStartBotAsk.gameNodeId)) { stub ->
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
        // 1. 按分路与阵营生成 AI 机器人昵称与默认头像资料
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
        // 2. 组装 AI 席位初始化请求对象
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
        // 1. 固定安排真人在 0 号蓝方上单席位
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
        // 2. 依次补齐其余 9 个友方与敌方 AI 席位
        for (seatIndex in 1..9) {
            val team = if (seatIndex < 5) 1 else 2
            val roleSlot = (seatIndex % 5) + 1
            seatList.add(buildBotSeatInit(seatIndex, team, roleSlot))
        }
        return seatList
    }
}
