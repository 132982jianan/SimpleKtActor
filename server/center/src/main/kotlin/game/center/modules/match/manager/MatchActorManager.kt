package game.center.modules.match.manager

import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.fishroommgr.FishRoomRouteService
import game.center.modules.match.model.MatchActorId
import game.center.modules.match.model.MatchActorState
import game.center.modules.match.model.MatchEntry
import game.center.modules.mjroommgr.MjRoomRouteService
import game.center.modules.roommgr.RoomRouteService
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.modules.id.IdService
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ErrorCode
import game.proto.PieceColor
import game.rpc.proto.CenterCancelMatchAnswer
import game.rpc.proto.CenterCancelMatchAsk
import game.rpc.proto.CenterJoinMatchAnswer
import game.rpc.proto.CenterJoinMatchAsk
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.FishRoomMgrQueryPlayerAsk
import game.rpc.proto.GameMatchSuccessAsk
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import game.rpc.proto.RoomCreateAsk
import game.rpc.proto.RoomMgrQueryPlayerAsk
import game.rpc.proto.RoomMgrRegisterAsk
import game.rpc.proto.RoomPlayerInit
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.random.Random

/*
 功能：MatchActor 生命周期与 100% Protobuf 全局 FIFO 匹配管理器。
 */
object MatchActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    // 跨模块房间路由唯一服务入口
    private val roomRouteService: RoomRouteService
        get() = SingletonFactory.getInst(RoomRouteService::class.java)

    private val ddzRoomRouteService: DdzRoomRouteService
        get() = SingletonFactory.getInst(DdzRoomRouteService::class.java)

    private val mjRoomRouteService: MjRoomRouteService
        get() = SingletonFactory.getInst(MjRoomRouteService::class.java)

    private val fishRoomRouteService: FishRoomRouteService
        get() = SingletonFactory.getInst(FishRoomRouteService::class.java)

    /*
     功能：取得 Actor 的当前状态，首次投递时初始化状态。
     */
    private fun getOrCreateState(actor: Actor<MatchActorId, MatchActorState>, spawning: Boolean): MatchActorState {
        if (spawning || !actor.hasState()) {
            actor.state = MatchActorState()
        }
        return actor.state
    }

    /*
     功能：将玩家加入全局匹配队列并尝试配对。
     */
    suspend fun handleMatchJoinQueue(
        actor: Actor<MatchActorId, MatchActorState>,
        request: CenterJoinMatchAsk,
        spawning: Boolean,
    ): CenterJoinMatchAnswer {
        val state = getOrCreateState(actor, spawning)
        return handleJoin(state, request)
    }

    /*
     功能：将玩家移出匹配队列，返回实际移除结果供 Game 判定退款。
     */
    fun handleMatchCancelQueue(
        actor: Actor<MatchActorId, MatchActorState>,
        request: CenterCancelMatchAsk,
        spawning: Boolean,
    ): CenterCancelMatchAnswer {
        val state = getOrCreateState(actor, spawning)
        val removedFromQueue = state.playerId2MatchEntryMap.remove(request.playerId) != null
        return CenterCancelMatchAnswer.newBuilder()
            .setCode(if (removedFromQueue) ErrorCode.ErrOk else ErrorCode.MatchNotInQueue)
            .setRemoved(removedFromQueue)
            .build()
    }

    /*
     功能：使用 Protobuf 投递玩家加入匹配队列请求。
     */
    suspend fun callMatchActorJoinMatch(request: CenterJoinMatchAsk): CenterJoinMatchAnswer {
        return actorManagerService.callProto(MatchActorId, request)
            ?: CenterJoinMatchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：使用 Protobuf 投递玩家取消匹配请求。
     */
    suspend fun callMatchActorCancelMatch(request: CenterCancelMatchAsk): CenterCancelMatchAnswer {
        return actorManagerService.callProto(MatchActorId, request)
            ?: CenterCancelMatchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).setRemoved(false).build()
    }

    /*
     功能：检查是否在房间或队列中，再将玩家加入先进先出队列。
     */
    private suspend fun handleJoin(state: MatchActorState, req: CenterJoinMatchAsk): CenterJoinMatchAnswer {
        val playerId = req.brief.playerId

        val roomQuery = roomRouteService.callRoomManagerActorQueryPlayerRoom(
            RoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (roomQuery.inRoom) {
            return CenterJoinMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setQueueSize(state.playerId2MatchEntryMap.size)
                .build()
        }
        val ddzRoomQuery = ddzRoomRouteService.callDdzRoomMgrActorQueryPlayerRoom(
            DdzRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (ddzRoomQuery.inRoom) {
            return CenterJoinMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setQueueSize(state.playerId2MatchEntryMap.size)
                .build()
        }
        val mjRoomQuery = mjRoomRouteService.callMjRoomMgrActorQueryPlayerRoom(
            MjRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (mjRoomQuery.inRoom) {
            return CenterJoinMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setQueueSize(state.playerId2MatchEntryMap.size)
                .build()
        }
        val fishRoomQuery = fishRoomRouteService.callFishRoomMgrActorQueryPlayerRoom(
            FishRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (fishRoomQuery.inRoom) {
            return CenterJoinMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setQueueSize(state.playerId2MatchEntryMap.size)
                .build()
        }
        if (state.playerId2MatchEntryMap.containsKey(playerId)) {
            return CenterJoinMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInQueue)
                .setQueueSize(state.playerId2MatchEntryMap.size)
                .build()
        }

        state.playerId2MatchEntryMap[playerId] = MatchEntry(
            brief = req.brief,
            gameNodeId = NodeId(req.gameNodeId),
            joinAt = GameClock.nowMillis(),
        )
        logger.info { "玩家进入匹配队列: playerId=$playerId, queueSize=${state.playerId2MatchEntryMap.size}" }

        if (state.playerId2MatchEntryMap.size >= 2) {
            tryPairTopTwo(state)
        }
        return CenterJoinMatchAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setQueueSize(state.playerId2MatchEntryMap.size)
            .build()
    }

    /*
     功能：取队首两人并分配黑白方，在可用 Room 节点创建对局。
     */
    private suspend fun tryPairTopTwo(state: MatchActorState) {
        val roomNode = NacosServiceDiscovery.chooseRoundRobin(NodeKind.room)
        if (roomNode == null) {
            logger.warn { "当前无可用 Room 节点，暂缓配对" }
            return
        }

        val iterator = state.playerId2MatchEntryMap.entries.iterator()
        val firstMatchEntry = iterator.next().value
        iterator.remove()
        val secondMatchEntry = iterator.next().value
        iterator.remove()

        val firstIsBlack = Random.nextBoolean()
        val blackMatchEntry = if (firstIsBlack) firstMatchEntry else secondMatchEntry
        val whiteMatchEntry = if (firstIsBlack) secondMatchEntry else firstMatchEntry
        val roomId = idService.newRoomId()

        val createResp = Cluster.callRoom(roomNode.nodeId) { stub ->
            stub.createRoom(
                RoomCreateAsk.newBuilder()
                    .setRoomId(roomId)
                    .addPlayers(
                        RoomPlayerInit.newBuilder()
                            .setBrief(blackMatchEntry.brief)
                            .setGameNodeId(blackMatchEntry.gameNodeId.id)
                            .setColor(PieceColor.PieceBlack.number)
                            .build(),
                    )
                    .addPlayers(
                        RoomPlayerInit.newBuilder()
                            .setBrief(whiteMatchEntry.brief)
                            .setGameNodeId(whiteMatchEntry.gameNodeId.id)
                            .setColor(PieceColor.PieceWhite.number)
                            .build(),
                    )
                    .build(),
            )
        }

        if (createResp == null || !createResp.ok) {
            logger.error { "Room.CreateRoom 失败，放回匹配队列: roomId=$roomId, msg=${createResp?.message}" }
            state.playerId2MatchEntryMap[firstMatchEntry.brief.playerId] = firstMatchEntry
            state.playerId2MatchEntryMap[secondMatchEntry.brief.playerId] = secondMatchEntry
            return
        }

        roomRouteService.callRoomManagerActorRegisterRoom(
            RoomMgrRegisterAsk.newBuilder()
                .setRoomId(roomId)
                .setRoomNodeId(roomNode.nodeId.id)
                .addPlayerIds(blackMatchEntry.brief.playerId)
                .addPlayerIds(whiteMatchEntry.brief.playerId)
                .build(),
        )

        postGameMatchSuccess(blackMatchEntry, whiteMatchEntry, roomId, roomNode.nodeId.id, PieceColor.PieceBlack.number)
        postGameMatchSuccess(whiteMatchEntry, blackMatchEntry, roomId, roomNode.nodeId.id, PieceColor.PieceWhite.number)
        logger.info {
            "匹配成功并建房: roomId=$roomId, roomNode=${roomNode.processName}, " +
                "black=${blackMatchEntry.brief.playerId}, white=${whiteMatchEntry.brief.playerId}"
        }
    }

    /*
     功能：将匹配成功的房间信息发送给玩家所在的 Game 节点。
     */
    private fun postGameMatchSuccess(
        self: MatchEntry,
        opponent: MatchEntry,
        roomId: Long,
        roomNodeId: Int,
        myColor: Int,
    ) {
        Cluster.postGame(self.gameNodeId) { stub ->
            stub.notifyMatchSuccess(
                GameMatchSuccessAsk.newBuilder()
                    .setPlayerId(self.brief.playerId)
                    .setRoomId(roomId)
                    .setRoomNodeId(roomNodeId)
                    .setOpponentId(opponent.brief.playerId)
                    .setOpponentName(opponent.brief.nickname)
                    .setMyColor(myColor)
                    .build(),
            )
        }
    }
}
