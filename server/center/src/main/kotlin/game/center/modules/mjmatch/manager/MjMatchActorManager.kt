package game.center.modules.mjmatch.manager

import game.center.modules.mjmatch.actor.MjMatchActor
import game.center.modules.ballroommgr.BallRoomRouteService
import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.fishroommgr.FishRoomRouteService
import game.center.modules.mjmatch.actor.MjMatchActorId
import game.center.modules.mjmatch.actor.MjMatchActorState
import game.center.modules.mjmatch.model.MjMatchEntry
import game.center.modules.gomokuroommgr.GomokuRoomRouteService
import game.center.modules.mjroommgr.MjRoomRouteService
import game.center.modules.mobaroommgr.MobaRoomRouteService
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.modules.id.IdService
import game.common.modules.mj.config.MjConfigModule
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ErrorCode
import game.rpc.proto.BallRoomMgrQueryPlayerAsk
import game.rpc.proto.CenterCancelMjMatchAnswer
import game.rpc.proto.CenterCancelMjMatchAsk
import game.rpc.proto.CenterJoinMjMatchAnswer
import game.rpc.proto.CenterJoinMjMatchAsk
import game.rpc.proto.CenterMjQueueStatsAnswer
import game.rpc.proto.CenterMjQueueStatsAsk
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.FishRoomMgrQueryPlayerAsk
import game.rpc.proto.GameMjMatchSuccessAsk
import game.rpc.proto.GomokuRoomMgrQueryPlayerAsk
import game.rpc.proto.MjRoomCreateAsk
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import game.rpc.proto.MjRoomMgrRegisterAsk
import game.rpc.proto.MjRoomPlayerInit
import game.rpc.proto.MobaRoomMgrQueryPlayerAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.random.Random

/*
 功能：MjMatchActor 生命周期与按场次 4 人 FIFO 匹配管理器（单向查询三玩法房间路由防跨玩法冲突）。
 */
object MjMatchActorManager : IService {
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

    private val logger = KotlinLogging.logger {}

    private fun getOrCreateState(
        actor: MjMatchActor,
        spawning: Boolean,
    ): MjMatchActorState {
        if (spawning || !actor.hasState()) {
            actor.state = MjMatchActorState()
        }
        return actor.state
    }

    /*
     功能：返回当前各麻将场次正在排队人数快照。
     */
    fun handleMjQueueStats(
        actor: MjMatchActor,
        spawning: Boolean,
    ): CenterMjQueueStatsAnswer {
        val state = getOrCreateState(actor, spawning)
        val builder = CenterMjQueueStatsAnswer.newBuilder()
        for ((tierId, queue) in state.tierId2MatchQueueMap) {
            if (queue.isNotEmpty()) {
                builder.putTierId2QueueSizeMap(tierId, queue.size)
            }
        }
        return builder.build()
    }

    /*
     功能：单向校验跨玩法房间互斥后加入指定场次 4 人队列，满 4 人即轮询选 Room 节点创建麻将对局。
     */
    suspend fun handleMjMatchJoinQueue(
        actor: MjMatchActor,
        request: CenterJoinMjMatchAsk,
        spawning: Boolean,
    ): CenterJoinMjMatchAnswer {
        val state = getOrCreateState(actor, spawning)
        val playerId = request.brief.playerId
        val tierId = request.tierId
        val tierConfig = MjConfigModule.getEnabledTier(tierId)
            ?: return CenterJoinMjMatchAnswer.newBuilder()
                .setCode(ErrorCode.MjTierNotFound)
                .setTierId(tierId)
                .build()

        // 单向只读校验：是否已在五子棋、斗地主或麻将房间
        val gomokuRoom = gomokuRoomRouteService.callGomokuRoomMgrActorQueryPlayerRoom(
            GomokuRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (gomokuRoom.inRoom) {
            return CenterJoinMjMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }
        val ddzRoom = ddzRoomRouteService.callDdzRoomMgrActorQueryPlayerRoom(
            DdzRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (ddzRoom.inRoom) {
            return CenterJoinMjMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }
        val mjRoom = mjRoomRouteService.callMjRoomMgrActorQueryPlayerRoom(
            MjRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (mjRoom.inRoom) {
            return CenterJoinMjMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }
        val fishRoom = fishRoomRouteService.callFishRoomMgrActorQueryPlayerRoom(
            FishRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (fishRoom.inRoom) {
            return CenterJoinMjMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }
        val mobaRoom = mobaRoomRouteService.callMobaRoomMgrActorQueryPlayerRoom(
            MobaRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (mobaRoom.inRoom || mobaRoom.inCustomLobby) {
            return CenterJoinMjMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }
        val ballRoom = ballRoomRouteService.callBallRoomMgrActorQueryPlayerRoom(
            BallRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (ballRoom.inRoom) {
            return CenterJoinMjMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }

        if (state.playerId2TierIdMap.containsKey(playerId)) {
            val currentTierId = state.playerId2TierIdMap.getValue(playerId)
            val currentSize = state.tierId2MatchQueueMap[currentTierId]?.size ?: 0
            return CenterJoinMjMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInQueue)
                .setTierId(currentTierId)
                .setQueueSize(currentSize)
                .build()
        }

        val queue = state.tierId2MatchQueueMap.computeIfAbsent(tierId) { LinkedHashMap() }
        queue[playerId] = MjMatchEntry(
            brief = request.brief,
            gameNodeId = NodeId(request.gameNodeId),
            tierId = tierId,
            joinAt = GameClock.nowMillis(),
        )
        state.playerId2TierIdMap[playerId] = tierId
        logger.info { "玩家进入麻将匹配队列: playerId=$playerId, tierId=$tierId, queueSize=${queue.size}" }

        if (queue.size >= 4) {
            tryPairTopFour(state, tierId, tierConfig.name, queue)
        }
        return CenterJoinMjMatchAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setTierId(tierId)
            .setQueueSize(queue.size)
            .build()
    }

    /*
     功能：将玩家移出麻将匹配队列。
     */
    fun handleMjMatchCancelQueue(
        actor: MjMatchActor,
        request: CenterCancelMjMatchAsk,
        spawning: Boolean,
    ): CenterCancelMjMatchAnswer {
        val state = getOrCreateState(actor, spawning)
        val tierId = state.playerId2TierIdMap.remove(request.playerId)
        val removed = if (tierId != null) {
            state.tierId2MatchQueueMap[tierId]?.remove(request.playerId) != null
        } else {
            false
        }
        return CenterCancelMjMatchAnswer.newBuilder()
            .setCode(if (removed) ErrorCode.ErrOk else ErrorCode.MatchNotInQueue)
            .setRemoved(removed)
            .build()
    }

    /*
     功能：向 MjMatchActor 投递查询各麻将场次排队人数的 Protobuf 请求。
     */
    suspend fun callMjMatchActorQueueStats(request: CenterMjQueueStatsAsk): CenterMjQueueStatsAnswer {
        return actorManagerService.callProto(MjMatchActorId, request)
            ?: CenterMjQueueStatsAnswer.getDefaultInstance()
    }

    /*
     功能：向 MjMatchActor 投递加入麻将匹配队列的 Protobuf 请求。
     */
    suspend fun callMjMatchActorJoinMatch(request: CenterJoinMjMatchAsk): CenterJoinMjMatchAnswer {
        return actorManagerService.callProto(MjMatchActorId, request)
            ?: CenterJoinMjMatchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).setTierId(request.tierId).build()
    }

    /*
     功能：向 MjMatchActor 投递取消麻将匹配的 Protobuf 请求。
     */
    suspend fun callMjMatchActorCancelMatch(request: CenterCancelMjMatchAsk): CenterCancelMjMatchAnswer {
        return actorManagerService.callProto(MjMatchActorId, request)
            ?: CenterCancelMjMatchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).setRemoved(false).build()
    }

    private suspend fun tryPairTopFour(
        state: MjMatchActorState,
        tierId: Int,
        tierName: String,
        queue: LinkedHashMap<Long, MjMatchEntry>,
    ) {
        val roomNode = NacosServiceDiscovery.chooseRoundRobin(NodeKind.room)
        if (roomNode == null) {
            logger.warn { "当前无可用 Room 节点，暂缓麻将配对: tierId=$tierId" }
            return
        }

        val iterator = queue.entries.iterator()
        val picked = mutableListOf<MjMatchEntry>()
        repeat(4) {
            val entry = iterator.next().value
            iterator.remove()
            state.playerId2TierIdMap.remove(entry.brief.playerId)
            picked.add(entry)
        }

        val seatedEntries = picked.shuffled(Random)
        val roomId = idService.newMjRoomId()
        val createAskBuilder = MjRoomCreateAsk.newBuilder()
            .setRoomId(roomId)
            .setTierId(tierId)
        for ((seat, entry) in seatedEntries.withIndex()) {
            createAskBuilder.addPlayers(
                MjRoomPlayerInit.newBuilder()
                    .setBrief(entry.brief)
                    .setGameNodeId(entry.gameNodeId.id)
                    .setSeat(seat)
                    .build(),
            )
        }

        val createResp = Cluster.callMjRoom(roomNode.nodeId) { stub ->
            stub.createMjRoom(createAskBuilder.build())
        }
        if (createResp == null || !createResp.ok) {
            logger.error { "MjRoom.CreateMjRoom 失败，放回麻将匹配队列: roomId=$roomId, msg=${createResp?.message}" }
            for (entry in picked) {
                queue[entry.brief.playerId] = entry
                state.playerId2TierIdMap[entry.brief.playerId] = tierId
            }
            return
        }

        mjRoomRouteService.callMjRoomMgrActorRegisterRoom(
            MjRoomMgrRegisterAsk.newBuilder()
                .setRoomId(roomId)
                .setRoomNodeId(roomNode.nodeId.id)
                .setTierId(tierId)
                .addAllPlayerIds(seatedEntries.map { it.brief.playerId })
                .build(),
        )

        for ((seat, entry) in seatedEntries.withIndex()) {
            Cluster.postGame(entry.gameNodeId) { stub ->
                stub.notifyMjMatchSuccess(
                    GameMjMatchSuccessAsk.newBuilder()
                        .setPlayerId(entry.brief.playerId)
                        .setRoomId(roomId)
                        .setRoomNodeId(roomNode.nodeId.id)
                        .setTierId(tierId)
                        .setTierName(tierName)
                        .setMySeat(seat)
                        .build(),
                )
            }
        }
        logger.info {
            "麻将匹配成功并建房: roomId=$roomId, tierId=$tierId, roomNode=${roomNode.processName}, " +
                "players=${seatedEntries.map { it.brief.playerId }}"
        }
    }
}
