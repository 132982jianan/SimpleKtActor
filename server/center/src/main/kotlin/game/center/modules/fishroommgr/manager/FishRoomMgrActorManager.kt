package game.center.modules.fishroommgr.manager

import game.center.modules.fishroommgr.actor.FishRoomMgrActor
import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.fishroommgr.actor.FishRoomMgrActorId
import game.center.modules.fishroommgr.actor.FishRoomMgrActorState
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

    private fun ensureState(fishRoomMgrActor: FishRoomMgrActor): FishRoomMgrActorState {
        if (!fishRoomMgrActor.hasState()) {
            fishRoomMgrActor.state = FishRoomMgrActorState()
        }
        return fishRoomMgrActor.state
    }

    /*
     功能：统计各捕鱼场次当前活跃房间数与在座/观战总人数。
     */
    fun handleFishRoomTierStats(fishRoomMgrActor: FishRoomMgrActor): CenterFishTierStatsAnswer {
        // 1. 遍历各捕鱼场次房间集合，累加活跃房间数与在座/观战总人数
        val fishRoomMgrActorState = ensureState(fishRoomMgrActor)
        val answerBuilder = CenterFishTierStatsAnswer.newBuilder()
        for ((tierId, roomIds) in fishRoomMgrActorState.tierId2RoomIdSetMap) {
            var activeRooms = 0
            var totalPlayers = 0
            for (roomId in roomIds) {
                val summary = fishRoomMgrActorState.roomId2FishRoomSummaryMap[roomId] ?: continue
                activeRooms++
                totalPlayers += summary.totalPlayers()
            }
            // 2. 将非空场次的统计结果写入协议响应
            if (activeRooms > 0) {
                answerBuilder.putTierId2RoomCountMap(tierId, activeRooms)
                answerBuilder.putTierId2PlayerCountMap(tierId, totalPlayers)
            }
        }
        return answerBuilder.build()
    }

    /*
     功能：返回指定捕鱼场次的活跃房间摘要列表（按在座人数降序、房号升序排序）。
     */
    fun handleFishRoomList(
        fishRoomMgrActor: FishRoomMgrActor,
        centerFishRoomListAsk: CenterFishRoomListAsk,
    ): CenterFishRoomListAnswer {
        // 1. 校验目标捕鱼场次配置有效性
        val fishRoomMgrActorState = ensureState(fishRoomMgrActor)
        val tierConfig = FishConfigModule.getEnabledTier(centerFishRoomListAsk.tierId)
            ?: return CenterFishRoomListAnswer.newBuilder()
                .setCode(ErrorCode.FishTierNotFound)
                .build()

        // 2. 收集该场次活跃房间摘要并按在座人数降序、房号升序排列
        val roomIds = fishRoomMgrActorState.tierId2RoomIdSetMap[tierConfig.tierId].orEmpty()
        val summaries = roomIds
            .mapNotNull { fishRoomMgrActorState.roomId2FishRoomSummaryMap[it] }
            .sortedWith(compareByDescending<FishRoomSummary> { it.seatedCount }.thenBy { it.roomId })

        // 3. 组装捕鱼房间列表响应
        val answerBuilder = CenterFishRoomListAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
        for (summary in summaries) {
            answerBuilder.addRooms(summary.toBriefProto())
        }
        return answerBuilder.build()
    }

    /*
     功能：单向校验跨玩法房间互斥，完成快速进房分配（优先未满座活跃房，无可用房自动轮询 Room 节点建房）或指定房间进房并登记玩家路由。
     */
    suspend fun handleFishRoomEnter(
        fishRoomMgrActor: FishRoomMgrActor,
        centerEnterFishRoomAsk: CenterEnterFishRoomAsk,
    ): CenterEnterFishRoomAnswer {
        val fishRoomMgrActorState = ensureState(fishRoomMgrActor)
        val playerId = centerEnterFishRoomAsk.playerId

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
        val existingRoomId = fishRoomMgrActorState.playerId2FishRoomIdMap[playerId]
        if (existingRoomId != null) {
            val existingRoom = fishRoomMgrActorState.roomId2FishRoomSummaryMap[existingRoomId]
            if (existingRoom != null) {
                if (centerEnterFishRoomAsk.roomId == 0L || centerEnterFishRoomAsk.roomId == existingRoom.roomId) {
                    return CenterEnterFishRoomAnswer.newBuilder()
                        .setCode(ErrorCode.ErrOk)
                        .setRoomId(existingRoom.roomId)
                        .setRoomNodeId(existingRoom.roomNodeId.id)
                        .setTierId(existingRoom.tierId)
                        .build()
                }
                return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build()
            } else {
                fishRoomMgrActorState.playerId2FishRoomIdMap.remove(playerId)
            }
        }

        // 3. 指定房间进入
        if (centerEnterFishRoomAsk.roomId > 0L) {
            val targetRoom = fishRoomMgrActorState.roomId2FishRoomSummaryMap[centerEnterFishRoomAsk.roomId]
                ?: return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.FishRoomNotFound).build()
            if (targetRoom.spectatorCount >= targetRoom.maxSpectators) {
                return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.FishRoomFull).build()
            }
            fishRoomMgrActorState.playerId2FishRoomIdMap[playerId] = targetRoom.roomId
            targetRoom.spectatorCount += 1
            return CenterEnterFishRoomAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setRoomId(targetRoom.roomId)
                .setRoomNodeId(targetRoom.roomNodeId.id)
                .setTierId(targetRoom.tierId)
                .build()
        }

        // 4. 快速进房：校验场次，优先选择有空座且已有人的同场次房间聚拢人气
        val tierConfig = FishConfigModule.getEnabledTier(centerEnterFishRoomAsk.tierId)
            ?: return CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.FishTierNotFound).build()

        val roomIdsInTier = fishRoomMgrActorState.tierId2RoomIdSetMap[tierConfig.tierId].orEmpty()
        val candidates = roomIdsInTier
            .mapNotNull { fishRoomMgrActorState.roomId2FishRoomSummaryMap[it] }
            .filter { it.spectatorCount < it.maxSpectators }

        val chosenRoom = candidates
            .filter { it.seatedCount < it.maxSeats && it.totalPlayers() > 0 }
            .maxWithOrNull(compareBy<FishRoomSummary> { it.seatedCount }.thenBy { it.totalPlayers() })
            ?: candidates.firstOrNull { it.seatedCount < it.maxSeats }

        if (chosenRoom != null) {
            fishRoomMgrActorState.playerId2FishRoomIdMap[playerId] = chosenRoom.roomId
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
        val fishRoomCreateAnswer = Cluster.callFishScene(roomNode.nodeId) { stub ->
            stub.createFishRoom(
                FishRoomCreateAsk.newBuilder()
                    .setRoomId(newRoomId)
                    .setTierId(tierConfig.tierId)
                    .build(),
            )
        }
        if (fishRoomCreateAnswer == null || !fishRoomCreateAnswer.ok) {
            logger.error { "创建捕鱼房间失败: roomId=$newRoomId, tierId=${tierConfig.tierId}, msg=${fishRoomCreateAnswer?.message}" }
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
        fishRoomMgrActorState.roomId2FishRoomSummaryMap[newRoomId] = summary
        fishRoomMgrActorState.tierId2RoomIdSetMap.computeIfAbsent(tierConfig.tierId) { LinkedHashSet() }.add(newRoomId)
        fishRoomMgrActorState.playerId2FishRoomIdMap[playerId] = newRoomId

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
        fishRoomMgrActor: FishRoomMgrActor,
        centerSyncFishRoomStatsAsk: CenterSyncFishRoomStatsAsk,
    ): CenterSyncFishRoomStatsAnswer {
        // 1. 更新房间内存摘要中的在座人数与观战人数
        val fishRoomMgrActorState = ensureState(fishRoomMgrActor)
        val summary = fishRoomMgrActorState.roomId2FishRoomSummaryMap[centerSyncFishRoomStatsAsk.roomId]
        if (summary != null) {
            summary.seatedCount = centerSyncFishRoomStatsAsk.seatedCount.coerceAtLeast(0)
            summary.spectatorCount = centerSyncFishRoomStatsAsk.spectatorCount.coerceAtLeast(0)
        }
        // 2. 清理已离房玩家的房间路由映射
        for (removedPlayerId in centerSyncFishRoomStatsAsk.removedPlayerIdsList) {
            if (fishRoomMgrActorState.playerId2FishRoomIdMap[removedPlayerId] == centerSyncFishRoomStatsAsk.roomId) {
                fishRoomMgrActorState.playerId2FishRoomIdMap.remove(removedPlayerId)
            }
        }
        return CenterSyncFishRoomStatsAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：处理捕鱼房间空房回收或停服注销，清理房间池与关联玩家路由索引。
     */
    fun handleFishRoomClosed(
        fishRoomMgrActor: FishRoomMgrActor,
        centerFishRoomClosedAsk: CenterFishRoomClosedAsk,
    ): CenterFishRoomClosedAnswer {
        // 1. 从房间摘要池与场次房间集合中移除目标房间
        val fishRoomMgrActorState = ensureState(fishRoomMgrActor)
        val removed = fishRoomMgrActorState.roomId2FishRoomSummaryMap.remove(centerFishRoomClosedAsk.roomId)
        if (removed != null) {
            fishRoomMgrActorState.tierId2RoomIdSetMap[removed.tierId]?.remove(centerFishRoomClosedAsk.roomId)
        }
        // 2. 清理请求列表中玩家以及兜底扫描残留的玩家路由映射
        for (playerId in centerFishRoomClosedAsk.playerIdsList) {
            if (fishRoomMgrActorState.playerId2FishRoomIdMap[playerId] == centerFishRoomClosedAsk.roomId) {
                fishRoomMgrActorState.playerId2FishRoomIdMap.remove(playerId)
            }
        }
        val stalePlayerIds = fishRoomMgrActorState.playerId2FishRoomIdMap.entries
            .filter { it.value == centerFishRoomClosedAsk.roomId }
            .map { it.key }
        for (stalePlayerId in stalePlayerIds) {
            fishRoomMgrActorState.playerId2FishRoomIdMap.remove(stalePlayerId)
        }
        logger.info { "注销捕鱼房间路由: roomId=${centerFishRoomClosedAsk.roomId}" }
        return CenterFishRoomClosedAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：单向只读查询指定玩家是否处于活跃捕鱼房间中。
     */
    fun handleFishRoomQueryPlayer(
        fishRoomMgrActor: FishRoomMgrActor,
        fishRoomMgrQueryPlayerAsk: FishRoomMgrQueryPlayerAsk,
    ): FishRoomMgrQueryPlayerAnswer {
        // 1. 按玩家 ID 查找绑定的捕鱼房间 ID 及其摘要信息
        val fishRoomMgrActorState = ensureState(fishRoomMgrActor)
        val roomId = fishRoomMgrActorState.playerId2FishRoomIdMap[fishRoomMgrQueryPlayerAsk.playerId]
        val summary = if (roomId != null) {
            fishRoomMgrActorState.roomId2FishRoomSummaryMap[roomId]
        } else {
            null
        }
        // 2. 返回玩家在房状态与对应 Room 节点及场次路由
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
    suspend fun callFishRoomMgrActorTierStats(
        centerFishTierStatsAsk: CenterFishTierStatsAsk,
    ): CenterFishTierStatsAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, centerFishTierStatsAsk)
            ?: CenterFishTierStatsAnswer.getDefaultInstance()
    }

    /*
     功能：向 FishRoomMgrActor 投递查询指定场次捕鱼房间列表请求。
     */
    suspend fun callFishRoomMgrActorRoomList(centerFishRoomListAsk: CenterFishRoomListAsk): CenterFishRoomListAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, centerFishRoomListAsk)
            ?: CenterFishRoomListAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：向 FishRoomMgrActor 投递进房分配与路由登记请求。
     */
    suspend fun callFishRoomMgrActorEnterRoom(centerEnterFishRoomAsk: CenterEnterFishRoomAsk): CenterEnterFishRoomAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, centerEnterFishRoomAsk)
            ?: CenterEnterFishRoomAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：向 FishRoomMgrActor 投递同步房间人数与玩家离房路由移除请求。
     */
    suspend fun callFishRoomMgrActorSyncStats(
        centerSyncFishRoomStatsAsk: CenterSyncFishRoomStatsAsk,
    ): CenterSyncFishRoomStatsAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, centerSyncFishRoomStatsAsk)
            ?: CenterSyncFishRoomStatsAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 FishRoomMgrActor 投递捕鱼房间关闭注销请求。
     */
    suspend fun callFishRoomMgrActorRoomClosed(
        centerFishRoomClosedAsk: CenterFishRoomClosedAsk,
    ): CenterFishRoomClosedAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, centerFishRoomClosedAsk)
            ?: CenterFishRoomClosedAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：向 FishRoomMgrActor 投递查询玩家当前捕鱼房间路由的只读请求。
     */
    suspend fun callFishRoomMgrActorQueryPlayerRoom(
        fishRoomMgrQueryPlayerAsk: FishRoomMgrQueryPlayerAsk,
    ): FishRoomMgrQueryPlayerAnswer {
        return actorManagerService.callProto(FishRoomMgrActorId, fishRoomMgrQueryPlayerAsk)
            ?: FishRoomMgrQueryPlayerAnswer.newBuilder().setInRoom(false).build()
    }
}
