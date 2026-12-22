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

    private fun ensureState(mjMatchActor: MjMatchActor): MjMatchActorState {
        if (!mjMatchActor.hasState()) {
            mjMatchActor.state = MjMatchActorState()
        }
        return mjMatchActor.state
    }

    /*
     功能：返回当前各麻将场次正在排队人数快照。
     */
    fun handleMjQueueStats(mjMatchActor: MjMatchActor): CenterMjQueueStatsAnswer {
        val mjMatchActorState = ensureState(mjMatchActor)
        val answerBuilder = CenterMjQueueStatsAnswer.newBuilder()
        for ((tierId, queue) in mjMatchActorState.tierId2MatchQueueMap) {
            if (queue.isNotEmpty()) {
                answerBuilder.putTierId2QueueSizeMap(tierId, queue.size)
            }
        }
        return answerBuilder.build()
    }

    /*
     功能：单向校验跨玩法房间互斥后加入指定场次 4 人队列，满 4 人即轮询选 Room 节点创建麻将对局。
     */
    suspend fun handleMjMatchJoinQueue(
        mjMatchActor: MjMatchActor,
        centerJoinMjMatchAsk: CenterJoinMjMatchAsk,
    ): CenterJoinMjMatchAnswer {
        // 1. 校验目标麻将场次配置有效性
        val mjMatchActorState = ensureState(mjMatchActor)
        val playerId = centerJoinMjMatchAsk.brief.playerId
        val tierId = centerJoinMjMatchAsk.tierId
        val tierConfig = MjConfigModule.getEnabledTier(tierId)
            ?: return CenterJoinMjMatchAnswer.newBuilder()
                .setCode(ErrorCode.MjTierNotFound)
                .setTierId(tierId)
                .build()

        // 2. 执行六玩法单向只读互斥检查，防止跨玩法重复进房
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

        // 3. 校验未重复排队后将玩家写入对应场次队列
        if (mjMatchActorState.playerId2TierIdMap.containsKey(playerId)) {
            val currentTierId = mjMatchActorState.playerId2TierIdMap.getValue(playerId)
            val currentSize = mjMatchActorState.tierId2MatchQueueMap[currentTierId]?.size ?: 0
            return CenterJoinMjMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInQueue)
                .setTierId(currentTierId)
                .setQueueSize(currentSize)
                .build()
        }

        val queue = mjMatchActorState.tierId2MatchQueueMap.computeIfAbsent(tierId) { LinkedHashMap() }
        queue[playerId] = MjMatchEntry(
            brief = centerJoinMjMatchAsk.brief,
            gameNodeId = NodeId(centerJoinMjMatchAsk.gameNodeId),
            tierId = tierId,
            joinAt = GameClock.nowMillis(),
        )
        mjMatchActorState.playerId2TierIdMap[playerId] = tierId
        logger.info { "玩家进入麻将匹配队列: playerId=$playerId, tierId=$tierId, queueSize=${queue.size}" }

        // 4. 队列满 4 人时立即触发配对建房并返回当前排队规模
        if (queue.size >= 4) {
            tryPairTopFour(mjMatchActorState, tierId, tierConfig.name, queue)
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
        mjMatchActor: MjMatchActor,
        centerCancelMjMatchAsk: CenterCancelMjMatchAsk,
    ): CenterCancelMjMatchAnswer {
        // 1. 移除玩家排队索引并从对应场次队列摘除
        val mjMatchActorState = ensureState(mjMatchActor)
        val tierId = mjMatchActorState.playerId2TierIdMap.remove(centerCancelMjMatchAsk.playerId)
        val removed = if (tierId != null) {
            mjMatchActorState.tierId2MatchQueueMap[tierId]?.remove(centerCancelMjMatchAsk.playerId) != null
        } else {
            false
        }
        // 2. 返回取消结果与错误码
        return CenterCancelMjMatchAnswer.newBuilder()
            .setCode(if (removed) ErrorCode.ErrOk else ErrorCode.MatchNotInQueue)
            .setRemoved(removed)
            .build()
    }

    /*
     功能：向 MjMatchActor 投递查询各麻将场次排队人数的 Protobuf 请求。
     */
    suspend fun callMjMatchActorQueueStats(centerMjQueueStatsAsk: CenterMjQueueStatsAsk): CenterMjQueueStatsAnswer {
        return actorManagerService.callProto(MjMatchActorId, centerMjQueueStatsAsk)
            ?: CenterMjQueueStatsAnswer.getDefaultInstance()
    }

    /*
     功能：向 MjMatchActor 投递加入麻将匹配队列的 Protobuf 请求。
     */
    suspend fun callMjMatchActorJoinMatch(centerJoinMjMatchAsk: CenterJoinMjMatchAsk): CenterJoinMjMatchAnswer {
        return actorManagerService.callProto(MjMatchActorId, centerJoinMjMatchAsk)
            ?: CenterJoinMjMatchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).setTierId(centerJoinMjMatchAsk.tierId).build()
    }

    /*
     功能：向 MjMatchActor 投递取消麻将匹配的 Protobuf 请求。
     */
    suspend fun callMjMatchActorCancelMatch(centerCancelMjMatchAsk: CenterCancelMjMatchAsk): CenterCancelMjMatchAnswer {
        return actorManagerService.callProto(MjMatchActorId, centerCancelMjMatchAsk)
            ?: CenterCancelMjMatchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).setRemoved(false).build()
    }

    private suspend fun tryPairTopFour(
        mjMatchActorState: MjMatchActorState,
        tierId: Int,
        tierName: String,
        queue: LinkedHashMap<Long, MjMatchEntry>,
    ) {
        // 1. 轮询选取可用 Room 节点，并从队头取出 4 名玩家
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
            mjMatchActorState.playerId2TierIdMap.remove(entry.brief.playerId)
            picked.add(entry)
        }

        // 2. 随机分配东南西北座位并调用 Room 创建麻将对局，失败则回滚入队
        val seatedEntries = picked.shuffled(Random)
        val roomId = idService.newMjRoomId()
        val mjRoomCreateAskBuilder = MjRoomCreateAsk.newBuilder()
            .setRoomId(roomId)
            .setTierId(tierId)
        for ((seat, entry) in seatedEntries.withIndex()) {
            mjRoomCreateAskBuilder.addPlayers(
                MjRoomPlayerInit.newBuilder()
                    .setBrief(entry.brief)
                    .setGameNodeId(entry.gameNodeId.id)
                    .setSeat(seat)
                    .build(),
            )
        }

        val mjRoomCreateAnswer = Cluster.callMjRoom(roomNode.nodeId) { stub ->
            stub.createMjRoom(mjRoomCreateAskBuilder.build())
        }
        if (mjRoomCreateAnswer == null || !mjRoomCreateAnswer.ok) {
            logger.error { "MjRoom.CreateMjRoom 失败，放回麻将匹配队列: roomId=$roomId, msg=${mjRoomCreateAnswer?.message}" }
            for (entry in picked) {
                queue[entry.brief.playerId] = entry
                mjMatchActorState.playerId2TierIdMap[entry.brief.playerId] = tierId
            }
            return
        }

        // 3. 登记麻将房间路由并通知 4 名玩家所在 Game 节点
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
