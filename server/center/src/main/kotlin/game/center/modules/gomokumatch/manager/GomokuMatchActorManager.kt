package game.center.modules.gomokumatch.manager

import game.center.modules.gomokumatch.actor.GomokuMatchActor
import game.center.modules.ballroommgr.BallRoomRouteService
import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.fishroommgr.FishRoomRouteService
import game.center.modules.gomokumatch.actor.GomokuMatchActorId
import game.center.modules.gomokumatch.actor.GomokuMatchActorState
import game.center.modules.gomokumatch.model.GomokuMatchEntry
import game.center.modules.gomokuroommgr.GomokuRoomRouteService
import game.center.modules.mjroommgr.MjRoomRouteService
import game.center.modules.mobaroommgr.MobaRoomRouteService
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
import game.proto.GomokuPieceColor
import game.rpc.proto.BallRoomMgrQueryPlayerAsk
import game.rpc.proto.CenterCancelGomokuMatchAnswer
import game.rpc.proto.CenterCancelGomokuMatchAsk
import game.rpc.proto.CenterJoinGomokuMatchAnswer
import game.rpc.proto.CenterJoinGomokuMatchAsk
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.FishRoomMgrQueryPlayerAsk
import game.rpc.proto.GameGomokuMatchSuccessAsk
import game.rpc.proto.GomokuRoomCreateAsk
import game.rpc.proto.GomokuRoomMgrQueryPlayerAsk
import game.rpc.proto.GomokuRoomMgrRegisterAsk
import game.rpc.proto.GomokuRoomPlayerInit
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import game.rpc.proto.MobaRoomMgrQueryPlayerAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.random.Random

/*
 功能：GomokuMatchActor 生命周期与 100% Protobuf 五子棋全局 FIFO 匹配管理器。
 */
object GomokuMatchActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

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

    private fun ensureState(gomokuMatchActor: GomokuMatchActor): GomokuMatchActorState {
        if (!gomokuMatchActor.hasState()) {
            gomokuMatchActor.state = GomokuMatchActorState()
        }
        return gomokuMatchActor.state
    }

    /*
     功能：将玩家加入五子棋全局匹配队列并尝试配对。
     */
    suspend fun handleGomokuMatchJoinQueue(
        gomokuMatchActor: GomokuMatchActor,
        centerJoinGomokuMatchAsk: CenterJoinGomokuMatchAsk,
    ): CenterJoinGomokuMatchAnswer {
        return handleJoin(ensureState(gomokuMatchActor), centerJoinGomokuMatchAsk)
    }

    /*
     功能：将玩家移出五子棋匹配队列，返回实际移除结果供 Game 判定退款。
     */
    fun handleGomokuMatchCancelQueue(
        gomokuMatchActor: GomokuMatchActor,
        centerCancelGomokuMatchAsk: CenterCancelGomokuMatchAsk,
    ): CenterCancelGomokuMatchAnswer {
        val gomokuMatchActorState = ensureState(gomokuMatchActor)
        val removedFromQueue = gomokuMatchActorState.playerId2MatchEntryMap.remove(centerCancelGomokuMatchAsk.playerId) != null
        return CenterCancelGomokuMatchAnswer.newBuilder()
            .setCode(if (removedFromQueue) ErrorCode.ErrOk else ErrorCode.MatchNotInQueue)
            .setRemoved(removedFromQueue)
            .build()
    }

    /*
     功能：使用 Protobuf 投递玩家加入五子棋匹配队列请求。
     */
    suspend fun callGomokuMatchActorJoinMatch(
        centerJoinGomokuMatchAsk: CenterJoinGomokuMatchAsk,
    ): CenterJoinGomokuMatchAnswer {
        return actorManagerService.callProto(GomokuMatchActorId, centerJoinGomokuMatchAsk)
            ?: CenterJoinGomokuMatchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：使用 Protobuf 投递玩家取消五子棋匹配请求。
     */
    suspend fun callGomokuMatchActorCancelMatch(
        centerCancelGomokuMatchAsk: CenterCancelGomokuMatchAsk,
    ): CenterCancelGomokuMatchAnswer {
        return actorManagerService.callProto(GomokuMatchActorId, centerCancelGomokuMatchAsk)
            ?: CenterCancelGomokuMatchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).setRemoved(false).build()
    }

    /*
     功能：检查是否在任一玩法房间或队列中，再将玩家加入先进先出队列。
     */
    private suspend fun handleJoin(
        gomokuMatchActorState: GomokuMatchActorState,
        centerJoinGomokuMatchAsk: CenterJoinGomokuMatchAsk,
    ): CenterJoinGomokuMatchAnswer {
        // 1. 执行六玩法单向只读互斥检查，防止跨玩法重复进房
        val playerId = centerJoinGomokuMatchAsk.brief.playerId

        val gomokuRoomQuery = gomokuRoomRouteService.callGomokuRoomMgrActorQueryPlayerRoom(
            GomokuRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (gomokuRoomQuery.inRoom) {
            return CenterJoinGomokuMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setQueueSize(gomokuMatchActorState.playerId2MatchEntryMap.size)
                .build()
        }
        val ddzRoomQuery = ddzRoomRouteService.callDdzRoomMgrActorQueryPlayerRoom(
            DdzRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (ddzRoomQuery.inRoom) {
            return CenterJoinGomokuMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setQueueSize(gomokuMatchActorState.playerId2MatchEntryMap.size)
                .build()
        }
        val mjRoomQuery = mjRoomRouteService.callMjRoomMgrActorQueryPlayerRoom(
            MjRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (mjRoomQuery.inRoom) {
            return CenterJoinGomokuMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setQueueSize(gomokuMatchActorState.playerId2MatchEntryMap.size)
                .build()
        }
        val fishRoomQuery = fishRoomRouteService.callFishRoomMgrActorQueryPlayerRoom(
            FishRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (fishRoomQuery.inRoom) {
            return CenterJoinGomokuMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setQueueSize(gomokuMatchActorState.playerId2MatchEntryMap.size)
                .build()
        }
        val mobaRoomQuery = mobaRoomRouteService.callMobaRoomMgrActorQueryPlayerRoom(
            MobaRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (mobaRoomQuery.inRoom || mobaRoomQuery.inCustomLobby) {
            return CenterJoinGomokuMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setQueueSize(gomokuMatchActorState.playerId2MatchEntryMap.size)
                .build()
        }
        val ballRoomQuery = ballRoomRouteService.callBallRoomMgrActorQueryPlayerRoom(
            BallRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        if (ballRoomQuery.inRoom) {
            return CenterJoinGomokuMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInRoom)
                .setQueueSize(gomokuMatchActorState.playerId2MatchEntryMap.size)
                .build()
        }
        // 2. 校验未重复排队后将玩家写入全局 FIFO 匹配队列
        if (gomokuMatchActorState.playerId2MatchEntryMap.containsKey(playerId)) {
            return CenterJoinGomokuMatchAnswer.newBuilder()
                .setCode(ErrorCode.MatchAlreadyInQueue)
                .setQueueSize(gomokuMatchActorState.playerId2MatchEntryMap.size)
                .build()
        }

        gomokuMatchActorState.playerId2MatchEntryMap[playerId] = GomokuMatchEntry(
            brief = centerJoinGomokuMatchAsk.brief,
            gameNodeId = NodeId(centerJoinGomokuMatchAsk.gameNodeId),
            joinAt = GameClock.nowMillis(),
        )
        logger.info { "玩家进入五子棋匹配队列: playerId=$playerId, queueSize=${gomokuMatchActorState.playerId2MatchEntryMap.size}" }

        // 3. 队列满 2 人时立即尝试配对开房并返回当前排队人数
        if (gomokuMatchActorState.playerId2MatchEntryMap.size >= 2) {
            tryPairTopTwo(gomokuMatchActorState)
        }
        return CenterJoinGomokuMatchAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setQueueSize(gomokuMatchActorState.playerId2MatchEntryMap.size)
            .build()
    }

    /*
     功能：取队首两人并分配黑白方，在可用 Room 节点创建五子棋对局。
     */
    private suspend fun tryPairTopTwo(gomokuMatchActorState: GomokuMatchActorState) {
        // 1. 轮询选取可用 Room 节点，并从队头取出 2 名匹配玩家随机分配黑白方
        val roomNode = NacosServiceDiscovery.chooseRoundRobin(NodeKind.room)
        if (roomNode == null) {
            logger.warn { "当前无可用 Room 节点，暂缓五子棋配对" }
            return
        }

        val iterator = gomokuMatchActorState.playerId2MatchEntryMap.entries.iterator()
        val firstMatchEntry = iterator.next().value
        iterator.remove()
        val secondMatchEntry = iterator.next().value
        iterator.remove()

        val firstIsBlack = Random.nextBoolean()
        val blackMatchEntry = if (firstIsBlack) firstMatchEntry else secondMatchEntry
        val whiteMatchEntry = if (firstIsBlack) secondMatchEntry else firstMatchEntry
        val roomId = idService.newGomokuRoomId()

        // 2. 调用目标 Room 节点创建五子棋对局，失败则放回队列
        val gomokuRoomCreateAnswer = Cluster.callGomokuRoom(roomNode.nodeId) { stub ->
            stub.createGomokuRoom(
                GomokuRoomCreateAsk.newBuilder()
                    .setRoomId(roomId)
                    .addPlayers(
                        GomokuRoomPlayerInit.newBuilder()
                            .setBrief(blackMatchEntry.brief)
                            .setGameNodeId(blackMatchEntry.gameNodeId.id)
                            .setColor(GomokuPieceColor.GomokuPieceBlack.number)
                            .build(),
                    )
                    .addPlayers(
                        GomokuRoomPlayerInit.newBuilder()
                            .setBrief(whiteMatchEntry.brief)
                            .setGameNodeId(whiteMatchEntry.gameNodeId.id)
                            .setColor(GomokuPieceColor.GomokuPieceWhite.number)
                            .build(),
                    )
                    .build(),
            )
        }

        if (gomokuRoomCreateAnswer == null || !gomokuRoomCreateAnswer.ok) {
            logger.error { "Room.CreateGomokuRoom 失败，放回匹配队列: roomId=$roomId, msg=${gomokuRoomCreateAnswer?.message}" }
            gomokuMatchActorState.playerId2MatchEntryMap[firstMatchEntry.brief.playerId] = firstMatchEntry
            gomokuMatchActorState.playerId2MatchEntryMap[secondMatchEntry.brief.playerId] = secondMatchEntry
            return
        }

        // 3. 注册五子棋房间路由并通知黑白双方所在 Game 节点
        gomokuRoomRouteService.callGomokuRoomMgrActorRegisterRoom(
            GomokuRoomMgrRegisterAsk.newBuilder()
                .setRoomId(roomId)
                .setRoomNodeId(roomNode.nodeId.id)
                .addPlayerIds(blackMatchEntry.brief.playerId)
                .addPlayerIds(whiteMatchEntry.brief.playerId)
                .build(),
        )

        postGameGomokuMatchSuccess(
            blackMatchEntry,
            whiteMatchEntry,
            roomId,
            roomNode.nodeId.id,
            GomokuPieceColor.GomokuPieceBlack.number,
        )
        postGameGomokuMatchSuccess(
            whiteMatchEntry,
            blackMatchEntry,
            roomId,
            roomNode.nodeId.id,
            GomokuPieceColor.GomokuPieceWhite.number,
        )
        logger.info {
            "五子棋匹配成功并建房: roomId=$roomId, roomNode=${roomNode.processName}, " +
                "black=${blackMatchEntry.brief.playerId}, white=${whiteMatchEntry.brief.playerId}"
        }
    }

    /*
     功能：将五子棋匹配成功的房间信息发送给玩家所在的 Game 节点。
     */
    private fun postGameGomokuMatchSuccess(
        selfMatchEntry: GomokuMatchEntry,
        opponentMatchEntry: GomokuMatchEntry,
        roomId: Long,
        roomNodeId: Int,
        myColor: Int,
    ) {
        // 1. 组装匹配成功通知并异步投递给玩家所在的 Game 节点
        Cluster.postGame(selfMatchEntry.gameNodeId) { stub ->
            stub.notifyGomokuMatchSuccess(
                GameGomokuMatchSuccessAsk.newBuilder()
                    .setPlayerId(selfMatchEntry.brief.playerId)
                    .setRoomId(roomId)
                    .setRoomNodeId(roomNodeId)
                    .setOpponentId(opponentMatchEntry.brief.playerId)
                    .setOpponentName(opponentMatchEntry.brief.nickname)
                    .setMyColor(myColor)
                    .build(),
            )
        }
    }
}
