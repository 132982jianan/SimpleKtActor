package game.center.modules.mobamatch.manager

import game.center.modules.mobamatch.actor.MobaMatchActor
import game.center.modules.ballroommgr.BallRoomRouteService
import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.fishroommgr.FishRoomRouteService
import game.center.modules.gomokuroommgr.GomokuRoomRouteService
import game.center.modules.mjroommgr.MjRoomRouteService
import game.center.modules.mobamatch.actor.MobaMatchActorId
import game.center.modules.mobamatch.actor.MobaMatchActorState
import game.center.modules.mobamatch.model.MobaMatchEntry
import game.center.modules.mobaroommgr.MobaRoomRouteService
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.modules.id.IdService
import game.common.modules.moba.config.MobaConfigModule
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ErrorCode
import game.proto.HeadProfile
import game.proto.MobaAiDifficulty
import game.proto.MobaModeType
import game.proto.PlayerBrief
import game.rpc.proto.BallRoomMgrQueryPlayerAsk
import game.rpc.proto.CenterMobaMatchCancelAnswer
import game.rpc.proto.CenterMobaMatchCancelAsk
import game.rpc.proto.CenterMobaMatchStartAnswer
import game.rpc.proto.CenterMobaMatchStartAsk
import game.rpc.proto.CenterMobaModeStatsAnswer
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.FishRoomMgrQueryPlayerAsk
import game.rpc.proto.GameMobaMatchSuccessAsk
import game.rpc.proto.GomokuRoomMgrQueryPlayerAsk
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import game.rpc.proto.MobaMatchFillCheckAsk
import game.rpc.proto.MobaRoomCreateAsk
import game.rpc.proto.MobaRoomMgrQueryPlayerAsk
import game.rpc.proto.MobaRoomMgrRegisterAsk
import game.rpc.proto.MobaRoomSeatInitAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 功能：5v5 真人公共匹配队列管理器（默认严格 10 真人成局，支持配置化超时补 AI 开关与五玩法单向互斥）。
 */
object MobaMatchActorManager : IService {
    private val logger = KotlinLogging.logger {}
    private val matchTimerScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)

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

    private val mobaRoomRouteService: MobaRoomRouteService
        get() = SingletonFactory.getInst(MobaRoomRouteService::class.java)

    private val ballRoomRouteService: BallRoomRouteService
        get() = SingletonFactory.getInst(BallRoomRouteService::class.java)

    private fun ensureState(mobaMatchActor: MobaMatchActor): MobaMatchActorState {
        if (!mobaMatchActor.hasState()) {
            mobaMatchActor.state = MobaMatchActorState()
        }
        return mobaMatchActor.state
    }

    /*
     功能：查询当前 5v5 真人公共匹配排队人数。
     */
    suspend fun callModeStats(): CenterMobaModeStatsAnswer {
        return actorManagerService.callProto(
            MobaMatchActorId,
            game.rpc.proto.CenterMobaModeStatsAsk.getDefaultInstance(),
        ) ?: CenterMobaModeStatsAnswer.newBuilder().setPvpQueueSize(0).build()
    }

    /*
     功能：向 MobaMatchActor 投递加入 5v5 真人公共匹配请求。
     */
    suspend fun callMatchStart(centerMobaMatchStartAsk: CenterMobaMatchStartAsk): CenterMobaMatchStartAnswer {
        return actorManagerService.callProto(MobaMatchActorId, centerMobaMatchStartAsk)
            ?: CenterMobaMatchStartAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：向 MobaMatchActor 投递取消 5v5 真人公共匹配请求。
     */
    suspend fun callMatchCancel(centerMobaMatchCancelAsk: CenterMobaMatchCancelAsk): CenterMobaMatchCancelAnswer {
        return actorManagerService.callProto(MobaMatchActorId, centerMobaMatchCancelAsk)
            ?: CenterMobaMatchCancelAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    // ==================== Actor 邮箱内部方法 ====================

    /*
     功能：在 MobaMatchActor 邮箱内返回当前排队人数快照。
     */
    fun handleModeStats(mobaMatchActor: MobaMatchActor): CenterMobaModeStatsAnswer {
        val mobaMatchActorState = ensureState(mobaMatchActor)
        return CenterMobaModeStatsAnswer.newBuilder()
            .setPvpQueueSize(mobaMatchActorState.queueList.size)
            .build()
    }

    /*
     功能：在 MobaMatchActor 邮箱内校验五玩法互斥后将玩家加入 5v5 队列，凑满人数立即轮询 Room 建房。
     */
    suspend fun handleMatchStart(
        mobaMatchActor: MobaMatchActor,
        centerMobaMatchStartAsk: CenterMobaMatchStartAsk,
    ): CenterMobaMatchStartAnswer {
        // 1. 校验 5v5 模式开关、重复排队以及跨玩法单向房间互斥
        val mobaMatchActorState = ensureState(mobaMatchActor)
        val playerId = centerMobaMatchStartAsk.brief.playerId
        val modeConfig = MobaConfigModule.getModeConfig(MobaConfigModule.MODE_PVP_MATCH)
        if (modeConfig == null || !modeConfig.enabled) {
            return CenterMobaMatchStartAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        if (mobaMatchActorState.playerId2QueueEntryMap.containsKey(playerId)) {
            return CenterMobaMatchStartAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInQueue)
                .setQueueSize(mobaMatchActorState.queueList.size)
                .build()
        }

        // 五玩法单向只读互斥校验
        if (isPlayerInAnyRoom(playerId)) {
            return CenterMobaMatchStartAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setQueueSize(mobaMatchActorState.queueList.size)
                .build()
        }

        // 2. 将玩家加入 5v5 公共匹配 FIFO 队列
        val entry = MobaMatchEntry(
            playerId = playerId,
            gameNodeId = NodeId(centerMobaMatchStartAsk.gameNodeId),
            brief = centerMobaMatchStartAsk.brief,
            entryFeeBeans = centerMobaMatchStartAsk.entryFeeBeans,
            queuedAtMs = GameClock.nowMillis(),
        )
        mobaMatchActorState.queueList.addLast(entry)
        mobaMatchActorState.playerId2QueueEntryMap[playerId] = entry

        // 3. 凑满最小真人规模时出队建房（失败回滚队首），否则按配置启动超时补 AI 检查
        val minHumans = modeConfig.pvpMinHumans.coerceIn(1, 10)
        if (mobaMatchActorState.queueList.size >= minHumans) {
            val matchedList = ArrayList<MobaMatchEntry>(minHumans)
            repeat(minHumans) {
                val polled = mobaMatchActorState.queueList.removeFirst()
                mobaMatchActorState.playerId2QueueEntryMap.remove(polled.playerId)
                matchedList.add(polled)
            }
            val created = tryCreatePvpRoom(matchedList)
            if (!created) {
                // 建房失败时按原顺序放回队首
                for (rollbackEntry in matchedList.asReversed()) {
                    mobaMatchActorState.queueList.addFirst(rollbackEntry)
                    mobaMatchActorState.playerId2QueueEntryMap[rollbackEntry.playerId] = rollbackEntry
                }
                return CenterMobaMatchStartAnswer.newBuilder()
                    .setCode(ErrorCode.ErrServerBusy)
                    .setQueueSize(mobaMatchActorState.queueList.size)
                    .build()
            }
        } else if (modeConfig.pvpBotFillTimeoutSec > 0 && mobaMatchActorState.queueList.size == 1) {
            scheduleBotFillCheck(mobaMatchActorState, modeConfig.pvpBotFillTimeoutSec * 1000L)
        }

        return CenterMobaMatchStartAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setQueueSize(mobaMatchActorState.queueList.size)
            .build()
    }

    /*
     功能：在 MobaMatchActor 邮箱内将玩家从 5v5 匹配队列移除并返回应退还的入场豆。
     */
    fun handleMatchCancel(
        mobaMatchActor: MobaMatchActor,
        centerMobaMatchCancelAsk: CenterMobaMatchCancelAsk,
    ): CenterMobaMatchCancelAnswer {
        // 1. 从匹配索引与队列中移除该玩家
        val mobaMatchActorState = ensureState(mobaMatchActor)
        val removedEntry = mobaMatchActorState.playerId2QueueEntryMap.remove(centerMobaMatchCancelAsk.playerId)
            ?: return CenterMobaMatchCancelAnswer.newBuilder()
                .setCode(ErrorCode.MatchNotInQueue)
                .setRemoved(false)
                .setRefundBeans(0L)
                .build()
        mobaMatchActorState.queueList.removeIf { it.playerId == centerMobaMatchCancelAsk.playerId }
        // 2. 队列为空时取消补 AI 定时器，并返回应退还的入场豆
        if (mobaMatchActorState.queueList.isEmpty()) {
            mobaMatchActorState.fillCheckJob?.cancel()
            mobaMatchActorState.fillCheckJob = null
        }
        return CenterMobaMatchCancelAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRemoved(true)
            .setRefundBeans(removedEntry.entryFeeBeans)
            .build()
    }

    /*
     功能：可选配置化超时补 AI 触发处理（默认 pvpBotFillTimeoutSec = 0 关闭，热更开启后自动把队内真人补齐 AI 成局）。
     */
    suspend fun handleFillCheckTimeout(
        mobaMatchActor: MobaMatchActor,
        checkSequence: Long,
    ) {
        // 1. 校验定时序号有效性、队列非空与超时补 AI 配置开关
        val mobaMatchActorState = ensureState(mobaMatchActor)
        if (checkSequence != mobaMatchActorState.fillCheckSeq || mobaMatchActorState.queueList.isEmpty()) {
            return
        }
        val modeConfig = MobaConfigModule.getModeConfig(MobaConfigModule.MODE_PVP_MATCH) ?: return
        if (modeConfig.pvpBotFillTimeoutSec <= 0) {
            return
        }
        // 2. 取出最多 10 名队内真人尝试补 AI 建房，失败则按原序放回队首
        val takeCount = minOf(mobaMatchActorState.queueList.size, 10)
        val matchedList = ArrayList<MobaMatchEntry>(takeCount)
        repeat(takeCount) {
            val polled = mobaMatchActorState.queueList.removeFirst()
            mobaMatchActorState.playerId2QueueEntryMap.remove(polled.playerId)
            matchedList.add(polled)
        }
        val created = tryCreatePvpRoom(matchedList)
        if (!created) {
            for (rollbackEntry in matchedList.asReversed()) {
                mobaMatchActorState.queueList.addFirst(rollbackEntry)
                mobaMatchActorState.playerId2QueueEntryMap[rollbackEntry.playerId] = rollbackEntry
            }
        }
    }

    private suspend fun isPlayerInAnyRoom(playerId: Long): Boolean {
        // 1. 依次单向查询五子棋、斗地主、麻将与捕鱼房间占用状态
        if (gomokuRoomRouteService.callGomokuRoomMgrActorQueryPlayerRoom(
                GomokuRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
            ).inRoom
        ) {
            return true
        }
        if (ddzRoomRouteService.callDdzRoomMgrActorQueryPlayerRoom(
                DdzRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
            ).inRoom
        ) {
            return true
        }
        if (mjRoomRouteService.callMjRoomMgrActorQueryPlayerRoom(
                MjRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
            ).inRoom
        ) {
            return true
        }
        if (fishRoomRouteService.callFishRoomMgrActorQueryPlayerRoom(
                FishRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
            ).inRoom
        ) {
            return true
        }
        // 2. 查询 MOBA 房间/约战厅与球球房间占用状态
        val mobaQuery = mobaRoomRouteService.callMobaRoomMgrActorQueryPlayerRoom(
            MobaRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (mobaQuery.inRoom || mobaQuery.inCustomLobby) {
            return true
        }
        return ballRoomRouteService.callBallRoomMgrActorQueryPlayerRoom(
            BallRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        ).inRoom
    }

    private suspend fun tryCreatePvpRoom(matchedHumans: List<MobaMatchEntry>): Boolean {
        // 1. 轮询选取可用 Room 节点并生成房间与战报回放 ID
        val roomNode = NacosServiceDiscovery.chooseRoundRobin(NodeKind.room) ?: return false
        val roomId = idService.newMobaRoomId()
        val replayId = idService.newMobaReplayId()

        // 2. 蓝红阵营交错分配真人席位，并为剩余空位自动补齐 AI 席位初始化配置
        // 按蓝红交错分配真人，空位自动补 AI（10 真人时零 AI）
        val seatIndex2HumanMap = LinkedHashMap<Int, MobaMatchEntry>()
        val blueOrder = listOf(0, 1, 2, 3, 4)
        val redOrder = listOf(5, 6, 7, 8, 9)
        var bluePointer = 0
        var redPointer = 0
        for ((index, entry) in matchedHumans.withIndex()) {
            val targetSeat = if (index % 2 == 0) {
                blueOrder[bluePointer++]
            } else {
                redOrder[redPointer++]
            }
            seatIndex2HumanMap[targetSeat] = entry
        }

        val seatInitList = ArrayList<MobaRoomSeatInitAsk>(10)
        for (seatIndex in 0..9) {
            val team = if (seatIndex < 5) 1 else 2
            val roleSlot = (seatIndex % 5) + 1
            val humanEntry = seatIndex2HumanMap[seatIndex]
            if (humanEntry != null) {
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
                    .setHead(HeadProfile.newBuilder().setAvatarId((seatIndex % 6) + 1).setFrameId(1).build())
                    .build()
                seatInitList.add(
                    MobaRoomSeatInitAsk.newBuilder()
                        .setSeat(seatIndex)
                        .setTeam(team)
                        .setRoleSlot(roleSlot)
                        .setIsBot(true)
                        .setGameNodeId(0)
                        .setBrief(botBrief)
                        .build(),
                )
            }
        }

        // 3. 调用目标 Room 节点创建 MOBA 房间
        val mobaRoomCreateAnswer = Cluster.callMobaRoom(roomNode.nodeId) { stub ->
            stub.createMobaRoom(
                MobaRoomCreateAsk.newBuilder()
                    .setRoomId(roomId)
                    .setReplayId(replayId)
                    .setModeType(MobaModeType.MobaModePvpMatch)
                    .setAiDifficulty(MobaAiDifficulty.MobaAiNormal)
                    .addAllSeats(seatInitList)
                    .build(),
            )
        }
        if (mobaRoomCreateAnswer == null || !mobaRoomCreateAnswer.ok) {
            logger.warn { "5v5 真人匹配创建 MobaRoom 失败: roomId=$roomId, msg=${mobaRoomCreateAnswer?.message}" }
            return false
        }

        // 4. 登记活跃房间路由并逐个通知真人玩家所在 Game 切入对局
        mobaRoomRouteService.callMobaRoomMgrActorRegisterRoom(
            MobaRoomMgrRegisterAsk.newBuilder()
                .setRoomId(roomId)
                .setRoomNodeId(roomNode.nodeId.id)
                .setModeType(MobaModeType.MobaModePvpMatch.number)
                .addAllPlayerIds(matchedHumans.map { it.playerId })
                .build(),
        )

        for ((seatIndex, entry) in seatIndex2HumanMap) {
            val team = if (seatIndex < 5) 1 else 2
            Cluster.postGame(entry.gameNodeId) { stub ->
                stub.notifyMobaMatchSuccess(
                    GameMobaMatchSuccessAsk.newBuilder()
                        .setPlayerId(entry.playerId)
                        .setRoomId(roomId)
                        .setRoomNodeId(roomNode.nodeId.id)
                        .setModeType(MobaModeType.MobaModePvpMatch)
                        .setMySeat(seatIndex)
                        .setMyTeam(team)
                        .build(),
                )
            }
        }
        return true
    }

    private fun scheduleBotFillCheck(mobaMatchActorState: MobaMatchActorState, delayMillis: Long) {
        mobaMatchActorState.fillCheckJob?.cancel()
        val nextSequence = ++mobaMatchActorState.fillCheckSeq
        mobaMatchActorState.fillCheckJob = matchTimerScope.launch {
            delay(delayMillis.coerceAtLeast(1000L))
            actorManagerService.postProto(
                MobaMatchActorId,
                MobaMatchFillCheckAsk.newBuilder().setCheckSeq(nextSequence).build(),
            )
        }
    }
}
