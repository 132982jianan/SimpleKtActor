package game.center.modules.fishroommgr.manager

import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.fishroommgr.model.FishRoomMgrActorId
import game.center.modules.fishroommgr.model.FishRoomMgrActorState
import game.center.modules.fishroommgr.model.FishRoomSummary
import game.center.modules.gomokuroommgr.GomokuRoomRouteService
import game.center.modules.mjroommgr.MjRoomRouteService
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.modules.fish.config.FishConfigModule
import game.common.modules.id.IdService
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ErrorCode
import game.rpc.proto.CenterEnterFishRoomAnswer
import game.rpc.proto.CenterEnterFishRoomAsk
import game.rpc.proto.CenterFishRoomClosedAnswer
import game.rpc.proto.CenterFishRoomClosedAsk
import game.rpc.proto.CenterFishRoomListAnswer
import game.rpc.proto.CenterFishRoomListAsk
import game.rpc.proto.CenterFishTierStatsAnswer
import game.rpc.proto.CenterFishTierStatsAsk
import game.rpc.proto.CenterSyncFishRoomStatsAnswer
import game.rpc.proto.CenterSyncFishRoomStatsAsk
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.FishRoomCreateAsk
import game.rpc.proto.FishRoomMgrQueryPlayerAnswer
import game.rpc.proto.FishRoomMgrQueryPlayerAsk
import game.rpc.proto.GomokuRoomMgrQueryPlayerAsk
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：FishRoomMgrActor 生命周期与三场次动态捕鱼房间池管理器（查询列表、快速分配/自动轮询建房、4座+10观战索引与跨玩法互斥）。
 */
object FishRoomMgrActorManager : IService {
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

    private fun getOrCreateState(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        spawning: Boolean,
    ): FishRoomMgrActorState {
        if (spawning || !actor.hasState()) {
            actor.state = FishRoomMgrActorState()
        }
        return actor.state
    }

    /*
     功能：统计各捕鱼场次当前活跃房间数与在座/观战总人数。
     */
    fun handleFishRoomTierStats(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        spawning: Boolean,
    ): CenterFishTierStatsAnswer {
        val state = getOrCreateState(actor, spawning)
        val builder = CenterFishTierStatsAnswer.newBuilder()
        for ((tierId, roomIds) in state.tierId2RoomIdSetMap) {
            var activeRooms = 0
            var totalPlayers = 0
            for (roomId in roomIds) {
                val summary = state.roomId2FishRoomSummaryMap[roomId] ?: continue
                activeRooms++
                totalPlayers += summary.totalPlayers()
            }
            if (activeRooms > 0) {
                builder.putTierId2RoomCountMap(tierId, activeRooms)
                builder.putTierId2PlayerCountMap(tierId, totalPlayers)
            }
        }
        return builder.build()
    }

    /*
     功能：返回指定捕鱼场次的活跃房间摘要列表（按在座人数降序、房号升序排序）。
     */
    fun handleFishRoomList(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        request: CenterFishRoomListAsk,
        spawning: Boolean,
    ): CenterFishRoomListAnswer {
        val state = getOrCreateState(actor, spawning)
        val tierConfig = FishConfigModule.getEnabledTier(request.tierId)
            ?: return CenterFishRoomListAnswer.newBuilder()
                .setCode(ErrorCode.FishTierNotFound)
                .build()

        val roomIds = state.tierId2RoomIdSetMap[tierConfig.tierId].orEmpty()
        val summaries = roomIds
            .mapNotNull { state.roomId2FishRoomSummaryMap[it] }
            .sortedWith(compareByDescending<FishRoomSummary> { it.seatedCount }.thenBy { it.roomId })

        val builder = CenterFishRoomListAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
        for (summary in summaries) {
            builder.addRooms(summary.toBriefProto())
        }
        return builder.build()
    }

    /*
     功能：单向校验跨玩法房间互斥，完成快速进房分配（优先未满座活跃房，无可用房自动轮询 Room 节点建房）或指定房间进房并登记玩家路由。
     */
    suspend fun handleFishRoomEnter(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        request: CenterEnterFishRoomAsk,
        spawning: Boolean,
    ): CenterEnterFishRoomAnswer {
        val state = getOrCreateState(actor, spawning)
        val playerId = request.playerId

        // 1. 单向只读校验：不得与五子棋、斗地主或麻将对局冲突
        val gomokuRoom = gomokuRoomRouteService.callGomokuRoomMgrActorQueryPlayerRoom(
            GomokuRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (gomokuRoom.inRoom) {
            return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build()
        }
        val ddzRoom = ddzRoomRouteService.callDdzRoomMgrActorQueryPlayerRoom(
            DdzRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (ddzRoom.inRoom) {
            return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build()
        }
        val mjRoom = mjRoomRouteService.callMjRoomMgrActorQueryPlayerRoom(
            MjRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (mjRoom.inRoom) {
            return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build()
        }

        // 2. 若玩家已在某个捕鱼房间路由中
        val existingRoomId = state.playerId2FishRoomIdMap[playerId]
        if (existingRoomId != null) {
            val existingRoom = state.roomId2FishRoomSummaryMap[existingRoomId]
            if (existingRoom != null) {
                if (request.roomId == 0L || request.roomId == existingRoom.roomId) {
                    return CenterEnterFishRoomAnswer.newBuilder()
                        .setCode(ErrorCode.ErrOk)
                        .setRoomId(existingRoom.roomId)
                        .setRoomNodeId(existingRoom.roomNodeId.id)
                        .setTierId(existingRoom.tierId)
                        .build()
                }
                return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build()
            } else {
                state.playerId2FishRoomIdMap.remove(playerId)
            }
        }

        // 3. 指定房间进入
        if (request.roomId > 0L) {
            val targetRoom = state.roomId2FishRoomSummaryMap[request.roomId]
                ?: return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.FishRoomNotFound).build()
            if (targetRoom.spectatorCount >= targetRoom.maxSpectators) {
                return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.FishRoomFull).build()
            }
            state.playerId2FishRoomIdMap[playerId] = targetRoom.roomId
            targetRoom.spectatorCount += 1
            return CenterEnterFishRoomAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setRoomId(targetRoom.roomId)
                .setRoomNodeId(targetRoom.roomNodeId.id)
                .setTierId(targetRoom.tierId)
                .build()
        }

        // 4. 快速进房：校验场次，优先选择有空座且已有人的同场次房间聚拢人气
        val tierConfig = FishConfigModule.getEnabledTier(request.tierId)
            ?: return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.FishTierNotFound).build()

        val roomIdsInTier = state.tierId2RoomIdSetMap[tierConfig.tierId].orEmpty()
        val candidates = roomIdsInTier
            .mapNotNull { state.roomId2FishRoomSummaryMap[it] }
            .filter { it.spectatorCount < it.maxSpectators }

        val chosenRoom = candidates
            .filter { it.seatedCount < it.maxSeats && it.totalPlayers() > 0 }
            .maxWithOrNull(compareBy<FishRoomSummary> { it.seatedCount }.thenBy { it.totalPlayers() })
            ?: candidates.firstOrNull { it.seatedCount < it.maxSeats }

        if (chosenRoom != null) {
            state.playerId2FishRoomIdMap[playerId] = chosenRoom.roomId
            chosenRoom.spectatorCount += 1
            return CenterEnterFishRoomAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setRoomId(chosenRoom.roomId)
                .setRoomNodeId(chosenRoom.roomNodeId.id)
                .setTierId(chosenRoom.tierId)
                .build()
        }

        // 5. 无合适未满座房间时，轮询可用 Room 节点自动创建新捕鱼房间
        val roomNode = NacosServiceDiscovery.chooseRoundRobin(NodeKind.room)
            ?: return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()

        val newRoomId = idService.newFishRoomId()
        val createAnswer = Cluster.callFishScene(roomNode.nodeId) { stub ->
            stub.createFishRoom(
                FishRoomCreateAsk.newBuilder()
                    .setRoomId(newRoomId)
                    .setTierId(tierConfig.tierId)
                    .build(),
            )
        }
        if (createAnswer == null || !createAnswer.ok) {
            logger.error { "创建捕鱼房间失败: roomId=$newRoomId, tierId=${tierConfig.tierId}, msg=${createAnswer?.message}" }
            return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }

        val summary = FishRoomSummary(
            roomId = newRoomId,
            roomNodeId = roomNode.nodeId,
            tierId = tierConfig.tierId,
            maxSeats = tierConfig.maxSeats,
            maxSpectators = tierConfig.maxSpectators,
            seatedCount = 0,
            spectatorCount = 1,
            createdAt = GameClock.nowMillis(),
        )
        state.roomId2FishRoomSummaryMap[newRoomId] = summary
        state.tierId2RoomIdSetMap.computeIfAbsent(tierConfig.tierId) { LinkedHashSet() }.add(newRoomId)
        state.playerId2FishRoomIdMap[playerId] = newRoomId

        logger.info {
            "动态新建捕鱼房间并分配路由: roomId=$newRoomId, tierId=${tierConfig.tierId}, roomNode=${roomNode.processName}, playerId=$playerId"
        }
        return CenterEnterFishRoomAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRoomId(newRoomId)
            .setRoomNodeId(roomNode.nodeId.id)
            .setTierId(tierConfig.tierId)
            .build()
    }

    /*
     功能：同步 Room 上报的房间座位数/观战人数变动，并移除已离开该房间的玩家路由。
     */
    fun handleFishRoomSyncStats(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        request: CenterSyncFishRoomStatsAsk,
        spawning: Boolean,
    ): CenterSyncFishRoomStatsAnswer {
        val state = getOrCreateState(actor, spawning)
        val summary = state.roomId2FishRoomSummaryMap[request.roomId]
        if (summary != null) {
            summary.seatedCount = request.seatedCount.coerceAtLeast(0)
            summary.spectatorCount = request.spectatorCount.coerceAtLeast(0)
        }
        for (removedPlayerId in request.removedPlayerIdsList) {
            if (state.playerId2FishRoomIdMap[removedPlayerId] == request.roomId) {
                state.playerId2FishRoomIdMap.remove(removedPlayerId)
            }
        }
        return CenterSyncFishRoomStatsAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：处理捕鱼房间空房回收或停服注销，清理房间池与关联玩家路由索引。
     */
    fun handleFishRoomClosed(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        request: CenterFishRoomClosedAsk,
        spawning: Boolean,
    ): CenterFishRoomClosedAnswer {
        val state = getOrCreateState(actor, spawning)
        val removed = state.roomId2FishRoomSummaryMap.remove(request.roomId)
        if (removed != null) {
            state.tierId2RoomIdSetMap[removed.tierId]?.remove(request.roomId)
        }
        for (playerId in request.playerIdsList) {
            if (state.playerId2FishRoomIdMap[playerId] == request.roomId) {
                state.playerId2FishRoomIdMap.remove(playerId)
            }
        }
        val stalePlayerIds = state.playerId2FishRoomIdMap.entries
            .filter { it.value == request.roomId }
            .map { it.key }
        for (stalePlayerId in stalePlayerIds) {
            state.playerId2FishRoomIdMap.remove(stalePlayerId)
        }
        logger.info { "注销捕鱼房间路由: roomId=${request.roomId}" }
        return CenterFishRoomClosedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：单向只读查询指定玩家是否处于活跃捕鱼房间中。
     */
    fun handleFishRoomQueryPlayer(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        request: FishRoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): FishRoomMgrQueryPlayerAnswer {
        val state = getOrCreateState(actor, spawning)
        val roomId = state.playerId2FishRoomIdMap[request.playerId]
        val summary = if (roomId != null) {
            state.roomId2FishRoomSummaryMap[roomId]
        } else {
            null
        }
        return if (summary == null) {
            FishRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
        } else {
            FishRoomMgrQueryPlayerAnswer.newBuilder()
                .setInRoom(true)
                .setRoomId(summary.roomId)
                .setRoomNodeId(summary.roomNodeId.id)
                .setTierId(summary.tierId)
                .build()
        }
    }

    // ==================== Actor 投递方法 ====================

    /*
     功能：向 FishRoomMgrActor 投递查询各捕鱼场次房间与人数统计请求。
     */
    suspend fun callFishRoomMgrActorTierStats(request: CenterFishTierStatsAsk): CenterFishTierStatsAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, request)
            ?: CenterFishTierStatsAnswer.getDefaultInstance()
    }

    /*
     功能：向 FishRoomMgrActor 投递查询指定场次捕鱼房间列表请求。
     */
    suspend fun callFishRoomMgrActorRoomList(request: CenterFishRoomListAsk): CenterFishRoomListAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, request)
            ?: CenterFishRoomListAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：向 FishRoomMgrActor 投递进房分配与路由登记请求。
     */
    suspend fun callFishRoomMgrActorEnterRoom(request: CenterEnterFishRoomAsk): CenterEnterFishRoomAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, request)
            ?: CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：向 FishRoomMgrActor 投递同步房间人数与玩家离房路由移除请求。
     */
    suspend fun callFishRoomMgrActorSyncStats(request: CenterSyncFishRoomStatsAsk): CenterSyncFishRoomStatsAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, request)
            ?: CenterSyncFishRoomStatsAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 FishRoomMgrActor 投递捕鱼房间关闭注销请求。
     */
    suspend fun callFishRoomMgrActorRoomClosed(request: CenterFishRoomClosedAsk): CenterFishRoomClosedAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, request)
            ?: CenterFishRoomClosedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 FishRoomMgrActor 投递查询玩家当前捕鱼房间路由的只读请求。
     */
    suspend fun callFishRoomMgrActorQueryPlayerRoom(request: FishRoomMgrQueryPlayerAsk): FishRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, request)
            ?: FishRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }
}
