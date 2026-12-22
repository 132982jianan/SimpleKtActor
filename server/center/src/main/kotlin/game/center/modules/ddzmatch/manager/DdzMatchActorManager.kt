package game.center.modules.ddzmatch.manager

import game.center.modules.ballroommgr.BallRoomRouteService
import game.center.modules.ddzmatch.actor.DdzMatchActor
import game.center.modules.ddzmatch.actor.DdzMatchActorId
import game.center.modules.ddzmatch.actor.DdzMatchActorState
import game.center.modules.ddzmatch.model.DdzMatchEntry
import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.fishroommgr.FishRoomRouteService
import game.center.modules.gomokuroommgr.GomokuRoomRouteService
import game.center.modules.mjroommgr.MjRoomRouteService
import game.center.modules.mobaroommgr.MobaRoomRouteService
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.modules.ddz.config.DdzConfigModule
import game.common.modules.id.IdService
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ErrorCode
import game.rpc.proto.BallRoomMgrQueryPlayerAsk
import game.rpc.proto.CenterCancelDdzMatchAnswer
import game.rpc.proto.CenterCancelDdzMatchAsk
import game.rpc.proto.CenterDdzQueueStatsAnswer
import game.rpc.proto.CenterDdzQueueStatsAsk
import game.rpc.proto.CenterJoinDdzMatchAnswer
import game.rpc.proto.CenterJoinDdzMatchAsk
import game.rpc.proto.DdzRoomCreateAsk
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.DdzRoomMgrRegisterAsk
import game.rpc.proto.DdzRoomPlayerInit
import game.rpc.proto.FishRoomMgrQueryPlayerAsk
import game.rpc.proto.GameDdzMatchSuccessAsk
import game.rpc.proto.GomokuRoomMgrQueryPlayerAsk
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import game.rpc.proto.MobaRoomMgrQueryPlayerAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.random.Random

/*
 功能：DdzMatchActor 生命周期与按场次 3 人 FIFO 匹配管理器（单向查询五子棋与斗地主路由防跨玩法冲突）。
 */
object DdzMatchActorManager : IService {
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

    private fun ensureState(ddzMatchActor: DdzMatchActor): DdzMatchActorState {
        if (!ddzMatchActor.hasState()) {
            ddzMatchActor.state = DdzMatchActorState()
        }
        return ddzMatchActor.state
    }

    /*
     功能：返回当前各场次正在排队人数快照。
     */
    fun handleDdzQueueStats(ddzMatchActor: DdzMatchActor): CenterDdzQueueStatsAnswer {
        val ddzMatchActorState = ensureState(ddzMatchActor)
        val answerBuilder = CenterDdzQueueStatsAnswer.newBuilder()
        for ((tierId, queue) in ddzMatchActorState.tierId2MatchQueueMap) {
            if (queue.isNotEmpty()) {
                answerBuilder.putTierId2QueueSizeMap(tierId, queue.size)
            }
        }
        return answerBuilder.build()
    }

    /*
     功能：校验跨玩法房间互斥后加入指定场次 3 人队列，满 3 人即轮询选 Room 节点创建斗地主对局。
     */
    suspend fun handleDdzMatchJoinQueue(
        ddzMatchActor: DdzMatchActor,
        centerJoinDdzMatchAsk: CenterJoinDdzMatchAsk,
    ): CenterJoinDdzMatchAnswer {
        // 1. 校验目标斗地主场次配置有效性
        val ddzMatchActorState = ensureState(ddzMatchActor)
        val playerId = centerJoinDdzMatchAsk.brief.playerId
        val tierId = centerJoinDdzMatchAsk.tierId
        val tierConfig = DdzConfigModule.getEnabledTier(tierId)
            ?: return CenterJoinDdzMatchAnswer.newBuilder()
                .setCode(ErrorCode.DdzTierNotFound)
                .setTierId(tierId)
                .build()

        // 2. 执行六玩法单向只读互斥检查，防止玩家跨玩法重复进房
        // 单向只读校验：是否已在五子棋房间或斗地主房间
        val gomokuRoom = gomokuRoomRouteService.callGomokuRoomMgrActorQueryPlayerRoom(
            GomokuRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (gomokuRoom.inRoom) {
            return CenterJoinDdzMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }
        val ddzRoom = ddzRoomRouteService.callDdzRoomMgrActorQueryPlayerRoom(
            DdzRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (ddzRoom.inRoom) {
            return CenterJoinDdzMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }
        val mjRoom = mjRoomRouteService.callMjRoomMgrActorQueryPlayerRoom(
            MjRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (mjRoom.inRoom) {
            return CenterJoinDdzMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }
        val fishRoom = fishRoomRouteService.callFishRoomMgrActorQueryPlayerRoom(
            FishRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (fishRoom.inRoom) {
            return CenterJoinDdzMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }
        val mobaRoom = mobaRoomRouteService.callMobaRoomMgrActorQueryPlayerRoom(
            MobaRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (mobaRoom.inRoom || mobaRoom.inCustomLobby) {
            return CenterJoinDdzMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }
        val ballRoom = ballRoomRouteService.callBallRoomMgrActorQueryPlayerRoom(
            BallRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (ballRoom.inRoom) {
            return CenterJoinDdzMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setTierId(tierId)
                .build()
        }

        // 3. 校验未重复排队后将玩家写入对应场次队列
        if (ddzMatchActorState.playerId2TierIdMap.containsKey(playerId)) {
            val currentTierId = ddzMatchActorState.playerId2TierIdMap.getValue(playerId)
            val currentSize = ddzMatchActorState.tierId2MatchQueueMap[currentTierId]?.size ?: 0
            return CenterJoinDdzMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInQueue)
                .setTierId(currentTierId)
                .setQueueSize(currentSize)
                .build()
        }

        val queue = ddzMatchActorState.tierId2MatchQueueMap.computeIfAbsent(tierId) { LinkedHashMap() }
        queue[playerId] = DdzMatchEntry(
            brief = centerJoinDdzMatchAsk.brief,
            gameNodeId = NodeId(centerJoinDdzMatchAsk.gameNodeId),
            tierId = tierId,
            joinAt = GameClock.nowMillis(),
        )
        ddzMatchActorState.playerId2TierIdMap[playerId] = tierId
        logger.info { "玩家进入斗地主匹配队列: playerId=$playerId, tierId=$tierId, queueSize=${queue.size}" }

        // 4. 队列满 3 人时立即触发配对建房并返回最新排队规模
        if (queue.size >= 3) {
            tryPairTopThree(ddzMatchActorState, tierId, tierConfig.name, queue)
        }
        return CenterJoinDdzMatchAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setTierId(tierId)
            .setQueueSize(queue.size)
            .build()
    }

    /*
     功能：将玩家移出斗地主匹配队列。
     */
    fun handleDdzMatchCancelQueue(
        ddzMatchActor: DdzMatchActor,
        centerCancelDdzMatchAsk: CenterCancelDdzMatchAsk,
    ): CenterCancelDdzMatchAnswer {
        // 1. 移除玩家排队索引并从对应场次队列中摘除
        val ddzMatchActorState = ensureState(ddzMatchActor)
        val tierId = ddzMatchActorState.playerId2TierIdMap.remove(centerCancelDdzMatchAsk.playerId)
        val removed = if (tierId != null) {
            ddzMatchActorState.tierId2MatchQueueMap[tierId]?.remove(centerCancelDdzMatchAsk.playerId) != null
        } else {
            false
        }
        // 2. 返回取消结果与错误码
        return CenterCancelDdzMatchAnswer.newBuilder()
            .setCode(if (removed) ErrorCode.ErrOk else ErrorCode.MatchNotInQueue)
            .setRemoved(removed)
            .build()
    }

    /*
     功能：向 DdzMatchActor 投递查询各场次排队人数的 Protobuf 请求。
     */
    suspend fun callDdzMatchActorQueueStats(centerDdzQueueStatsAsk: CenterDdzQueueStatsAsk): CenterDdzQueueStatsAnswer {
        return actorManagerService.callProto(DdzMatchActorId, centerDdzQueueStatsAsk)
            ?: CenterDdzQueueStatsAnswer.getDefaultInstance()
    }

    /*
     功能：向 DdzMatchActor 投递加入斗地主匹配队列的 Protobuf 请求。
     */
    suspend fun callDdzMatchActorJoinMatch(centerJoinDdzMatchAsk: CenterJoinDdzMatchAsk): CenterJoinDdzMatchAnswer {
        return actorManagerService.callProto(DdzMatchActorId, centerJoinDdzMatchAsk)
            ?: CenterJoinDdzMatchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).setTierId(centerJoinDdzMatchAsk.tierId).build()
    }

    /*
     功能：向 DdzMatchActor 投递取消斗地主匹配的 Protobuf 请求。
     */
    suspend fun callDdzMatchActorCancelMatch(
        centerCancelDdzMatchAsk: CenterCancelDdzMatchAsk,
    ): CenterCancelDdzMatchAnswer {
        return actorManagerService.callProto(DdzMatchActorId, centerCancelDdzMatchAsk)
            ?: CenterCancelDdzMatchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).setRemoved(false).build()
    }

    private suspend fun tryPairTopThree(
        ddzMatchActorState: DdzMatchActorState,
        tierId: Int,
        tierName: String,
        queue: LinkedHashMap<Long, DdzMatchEntry>,
    ) {
        // 1. 轮询选取可用 Room 节点，并从队头取出 3 名玩家
        val roomNode = NacosServiceDiscovery.chooseRoundRobin(NodeKind.room)
        if (roomNode == null) {
            logger.warn { "当前无可用 Room 节点，暂缓斗地主配对: tierId=$tierId" }
            return
        }

        val iterator = queue.entries.iterator()
        val picked = mutableListOf<DdzMatchEntry>()
        repeat(3) {
            val entry = iterator.next().value
            iterator.remove()
            ddzMatchActorState.playerId2TierIdMap.remove(entry.brief.playerId)
            picked.add(entry)
        }

        // 2. 随机分配座位并调用 Room 节点创建斗地主房间，失败则回滚入队
        // 随机分配座位 0/1/2
        val seatedEntries = picked.shuffled(Random)
        val roomId = idService.newDdzRoomId()
        val ddzRoomCreateAskBuilder = DdzRoomCreateAsk.newBuilder()
            .setRoomId(roomId)
            .setTierId(tierId)
        for ((seat, entry) in seatedEntries.withIndex()) {
            ddzRoomCreateAskBuilder.addPlayers(
                DdzRoomPlayerInit.newBuilder()
                    .setBrief(entry.brief)
                    .setGameNodeId(entry.gameNodeId.id)
                    .setSeat(seat)
                    .build(),
            )
        }

        val ddzRoomCreateAnswer = Cluster.callDdzRoom(roomNode.nodeId) { stub ->
            stub.createDdzRoom(ddzRoomCreateAskBuilder.build())
        }
        if (ddzRoomCreateAnswer == null || !ddzRoomCreateAnswer.ok) {
            logger.error { "DdzRoom.CreateDdzRoom 失败，放回斗地主匹配队列: roomId=$roomId, msg=${ddzRoomCreateAnswer?.message}" }
            for (entry in picked) {
                queue[entry.brief.playerId] = entry
                ddzMatchActorState.playerId2TierIdMap[entry.brief.playerId] = tierId
            }
            return
        }

        // 3. 注册斗地主房间路由并通知 3 位玩家所在 Game 节点
        ddzRoomRouteService.callDdzRoomMgrActorRegisterRoom(
            DdzRoomMgrRegisterAsk.newBuilder()
                .setRoomId(roomId)
                .setRoomNodeId(roomNode.nodeId.id)
                .setTierId(tierId)
                .addAllPlayerIds(seatedEntries.map { it.brief.playerId })
                .build(),
        )

        for ((seat, entry) in seatedEntries.withIndex()) {
            Cluster.postGame(entry.gameNodeId) { stub ->
                stub.notifyDdzMatchSuccess(
                    GameDdzMatchSuccessAsk.newBuilder()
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
            "斗地主匹配成功并建房: roomId=$roomId, tierId=$tierId, roomNode=${roomNode.processName}, " +
                "players=${seatedEntries.map { it.brief.playerId }}"
        }
    }
}
