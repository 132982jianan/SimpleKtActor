package game.center.modules.ballmatch.manager

import game.center.modules.ballmatch.actor.BallMatchActor
import game.center.modules.ballmatch.actor.BallMatchActorId
import game.center.modules.ballmatch.actor.BallMatchActorState
import game.center.modules.ballmatch.model.BallMatchEntry
import game.center.modules.ballroommgr.BallRoomRouteService
import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.fishroommgr.FishRoomRouteService
import game.center.modules.gomokuroommgr.GomokuRoomRouteService
import game.center.modules.mjroommgr.MjRoomRouteService
import game.center.modules.mobaroommgr.MobaRoomRouteService
import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.modules.ball.config.BallConfigModule
import game.common.modules.id.IdService
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.BallMatchStartResp
import game.proto.ErrorCode
import game.rpc.proto.BallMatchCountdownAsk
import game.rpc.proto.BallRoomCreateAsk
import game.rpc.proto.BallRoomMgrQueryPlayerAsk
import game.rpc.proto.BallRoomMgrRegisterAsk
import game.rpc.proto.BallRoomParticipant
import game.rpc.proto.CenterBallMatchCancelAnswer
import game.rpc.proto.CenterBallMatchCancelAsk
import game.rpc.proto.CenterBallMatchStartAnswer
import game.rpc.proto.CenterBallMatchStartAsk
import game.rpc.proto.CenterBallTierStatsAnswer
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.FishRoomMgrQueryPlayerAsk
import game.rpc.proto.GameBallMatchSuccessAsk
import game.rpc.proto.GomokuRoomMgrQueryPlayerAsk
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import game.rpc.proto.MobaRoomMgrQueryPlayerAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 功能：球球大作战多场次匹配队列管理器，负责六玩法单向互斥检查、3~5s 最短等待倒计时自动补 AI 开房与 Room 轮询负载均衡。
 */
object BallMatchActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val ballRoomRouteService: BallRoomRouteService
        get() = SingletonFactory.getInst(BallRoomRouteService::class.java)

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

    private val logger = KotlinLogging.logger {}

    /*
     功能：确保 BallMatchActor 状态已初始化并注册关闭钩子清理倒计时任务。
     */
    private fun ensureState(actor: BallMatchActor): BallMatchActorState {
        if (!actor.hasState()) {
            val state = BallMatchActorState()
            actor.state = state
            actor.onClose {
                for (job in state.tierId2CountdownJobMap.values) {
                    job.cancel()
                }
                state.tierId2CountdownJobMap.clear()
            }
        }
        return actor.state
    }

    /*
     功能：查询球球各场次当前排队人数与在玩真人总人数。
     */
    suspend fun handleTierStats(actor: BallMatchActor): CenterBallTierStatsAnswer {
        val state = ensureState(actor)
        val playingStats = ballRoomRouteService.callBallRoomMgrActorTierPlayingStats()
        val builder = CenterBallTierStatsAnswer.newBuilder()
            .putAllTierId2PlayingCountMap(playingStats.tierId2PlayingCountMapMap)
        for ((tierId, queue) in state.tierId2QueueMap) {
            builder.putTierId2QueueCountMap(tierId, queue.size)
        }
        return builder.build()
    }

    /*
     功能：受理玩家加入球球指定场次匹配队列（校验六玩法互斥，启动短倒计时，人满立即开房）。
     */
    suspend fun handleJoinMatch(actor: BallMatchActor, ask: CenterBallMatchStartAsk): CenterBallMatchStartAnswer {
        // 1. 校验目标场次配置、重复排队与六玩法单向房间互斥
        val state = ensureState(actor)
        val playerId = ask.brief.playerId
        val tierConfig = BallConfigModule.getEnabledTier(ask.tierId)
            ?: return failJoin(ErrorCode.BallTierNotFound)

        if (state.playerId2TierIdMap.containsKey(playerId)) {
            return failJoin(ErrorCode.MatchAlreadyInQueue)
        }

        // 六玩法单向互斥检查（零分布式锁）
        if (isPlayerBusyInAnyRoom(playerId)) {
            return failJoin(ErrorCode.MatchAlreadyInRoom)
        }

        // 2. 将玩家加入指定场次队列并登记反查索引
        val nowMs = System.currentTimeMillis()
        val queue = state.tierId2QueueMap.getOrPut(tierConfig.tierId) { linkedMapOf() }
        val entry = BallMatchEntry(
            brief = ask.brief,
            gameNodeId = NodeId(ask.gameNodeId),
            tierId = tierConfig.tierId,
            boostMass = ask.boostMass,
            entryBeans = ask.entryBeans,
            joinedAtMs = nowMs,
        )
        queue[playerId] = entry
        state.playerId2TierIdMap[playerId] = tierConfig.tierId

        // 3. 若真人人数已达开房规模则立即开房，否则启动或复用短倒计时补 AI 开房
        if (queue.size >= tierConfig.targetPlayerCount) {
            // 真人已达目标规模，立即开房
            launchRoomForTier(state, tierConfig.tierId)
            return CenterBallMatchStartAnswer.newBuilder()
                .setResponse(
                    BallMatchStartResp.newBuilder()
                        .setCode(ErrorCode.ErrOk)
                        .setTierId(tierConfig.tierId)
                        .setQueueCount(0)
                        .setWaitRemainSec(0)
                        .build(),
                )
                .build()
        }

        // 若该场次尚未启动开房短倒计时，则启动 matchWaitSec（默认 3~5s）自动补 AI 开房倒计时
        val waitRemainSec: Int
        if (!state.tierId2CountdownJobMap.containsKey(tierConfig.tierId)) {
            val openAtMs = nowMs + tierConfig.matchWaitSec * 1000L
            state.tierId2OpenAtMsMap[tierConfig.tierId] = openAtMs
            val nextSeq = (state.tierId2CheckSeqMap[tierConfig.tierId] ?: 0L) + 1L
            state.tierId2CheckSeqMap[tierConfig.tierId] = nextSeq
            val targetTierId = tierConfig.tierId
            val waitMillis = tierConfig.matchWaitSec * 1000L
            state.tierId2CountdownJobMap[targetTierId] = CoroutineScope(Dispatcher.Scheduler).launch(
                CallOriginContext(CallOrigin.formatComponent("BallMatchActorManager.countdown")),
            ) {
                delay(waitMillis)
                actorManagerService.postProto(
                    BallMatchActorId,
                    BallMatchCountdownAsk.newBuilder()
                        .setTierId(targetTierId)
                        .setCheckSeq(nextSeq)
                        .build(),
                )
            }
            waitRemainSec = tierConfig.matchWaitSec
        } else {
            val openAtMs = state.tierId2OpenAtMsMap[tierConfig.tierId] ?: (nowMs + tierConfig.matchWaitSec * 1000L)
            waitRemainSec = ((openAtMs - nowMs).coerceAtLeast(0L) / 1000L).toInt().coerceAtLeast(1)
        }

        // 4. 返回当前排队人数与预计剩余等待秒数
        return CenterBallMatchStartAnswer.newBuilder()
            .setResponse(
                BallMatchStartResp.newBuilder()
                    .setCode(ErrorCode.ErrOk)
                    .setTierId(tierConfig.tierId)
                    .setQueueCount(queue.size)
                    .setWaitRemainSec(waitRemainSec)
                    .build(),
            )
            .build()
    }

    /*
     功能：受理玩家取消球球匹配队列，确认移出后返回应退还的门票豆与开局质量加成。
     */
    fun handleCancelMatch(actor: BallMatchActor, ask: CenterBallMatchCancelAsk): CenterBallMatchCancelAnswer {
        // 1. 从玩家反查表与场次队列中移除匹配记录
        val state = ensureState(actor)
        val tierId = state.playerId2TierIdMap.remove(ask.playerId)
            ?: return CenterBallMatchCancelAnswer.newBuilder()
                .setCode(ErrorCode.MatchNotInQueue)
                .setRemoved(false)
                .build()
        val queue = state.tierId2QueueMap[tierId]
        val removedEntry = queue?.remove(ask.playerId)
        // 2. 若队列已清空则取消对应场次的补 AI 倒计时任务，并返回需退还的资产
        if (queue != null && queue.isEmpty()) {
            state.tierId2CountdownJobMap.remove(tierId)?.cancel()
            state.tierId2OpenAtMsMap.remove(tierId)
        }
        return CenterBallMatchCancelAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRemoved(removedEntry != null)
            .setRefundBeans(removedEntry?.entryBeans ?: 0L)
            .setRefundBoost(removedEntry?.boostMass ?: 0)
            .build()
    }

    /*
     功能：短倒计时到点触发：将队列中全部等待真人打包并交由目标 Room 节点补齐房内 AI 立即开战。
     */
    suspend fun handleCountdownFire(actor: BallMatchActor, ask: BallMatchCountdownAsk) {
        // 1. 校验倒计时序号防止过期触发并清理计时器状态
        val state = ensureState(actor)
        val expectedSeq = state.tierId2CheckSeqMap[ask.tierId] ?: return
        if (ask.checkSeq != expectedSeq) {
            return
        }
        state.tierId2CountdownJobMap.remove(ask.tierId)
        state.tierId2OpenAtMsMap.remove(ask.tierId)
        // 2. 若场次队列仍有等待玩家则立即触发开房
        val queue = state.tierId2QueueMap[ask.tierId] ?: return
        if (queue.isEmpty()) {
            return
        }
        launchRoomForTier(state, ask.tierId)
    }

    private suspend fun launchRoomForTier(state: BallMatchActorState, tierId: Int) {
        // 1. 校验场次配置与队列非空，取消倒计时并轮询选定 Room 节点
        val tierConfig = BallConfigModule.getEnabledTier(tierId) ?: return
        val queue = state.tierId2QueueMap[tierId] ?: return
        if (queue.isEmpty()) {
            return
        }
        state.tierId2CountdownJobMap.remove(tierId)?.cancel()
        state.tierId2OpenAtMsMap.remove(tierId)

        val selectedRoomNode = NacosServiceDiscovery.chooseRoundRobin(NodeKind.room)
        if (selectedRoomNode == null) {
            logger.warn { "无可用 Room 节点，无法开启球球房间: tierId=$tierId, waiting=${queue.size}" }
            return
        }

        // 2. 从队列头部取出最多 targetPlayerCount 名真人并清理排队索引
        val batch = ArrayList<BallMatchEntry>()
        val iterator = queue.entries.iterator()
        while (iterator.hasNext() && batch.size < tierConfig.targetPlayerCount) {
            val entry = iterator.next().value
            batch.add(entry)
            iterator.remove()
            state.playerId2TierIdMap.remove(entry.brief.playerId)
        }
        if (batch.isEmpty()) {
            return
        }

        // 3. 调用目标 Room 节点创建球球房间，失败则将玩家放回队列防止资产丢失
        val roomId = idService.newBallRoomId()
        val createAskBuilder = BallRoomCreateAsk.newBuilder()
            .setRoomId(roomId)
            .setTierId(tierId)
        for (entry in batch) {
            createAskBuilder.addParticipants(
                BallRoomParticipant.newBuilder()
                    .setBrief(entry.brief)
                    .setGameNodeId(entry.gameNodeId.id)
                    .setBoostMass(entry.boostMass)
                    .setEntryBeans(entry.entryBeans)
                    .build(),
            )
        }

        val createAnswer = Cluster.callBallRoom(selectedRoomNode.nodeId) { stub ->
            stub.createBallRoom(createAskBuilder.build())
        }
        if (createAnswer == null || !createAnswer.ok) {
            // 创建失败：将玩家放回队列并等待下一轮重试（防止门票凭空蒸发）
            logger.warn { "创建球球房间失败，玩家退回匹配队列: roomId=$roomId, tierId=$tierId" }
            for (entry in batch) {
                queue[entry.brief.playerId] = entry
                state.playerId2TierIdMap[entry.brief.playerId] = tierId
            }
            return
        }

        // 4. 向房间路由表登记房间并通知所有参战玩家所在 Game 节点
        // 登记房间路由
        ballRoomRouteService.callBallRoomMgrActorRegisterRoom(
            BallRoomMgrRegisterAsk.newBuilder()
                .setRoomId(roomId)
                .setRoomNodeId(selectedRoomNode.nodeId.id)
                .setTierId(tierId)
                .addAllPlayerIds(batch.map { it.brief.playerId })
                .build(),
        )

        // 逐个通知参战玩家所在 Game 绑定房间并推送 BallMatchSuccessPush
        for (entry in batch) {
            Cluster.postGame(entry.gameNodeId) { stub ->
                stub.notifyBallMatchSuccess(
                    GameBallMatchSuccessAsk.newBuilder()
                        .setPlayerId(entry.brief.playerId)
                        .setRoomId(roomId)
                        .setRoomNodeId(selectedRoomNode.nodeId.id)
                        .setTierId(tierConfig.tierId)
                        .setTierName(tierConfig.tierName)
                        .setMapSize(tierConfig.mapSize)
                        .setRoundDurationSec(tierConfig.roundDurationSec)
                        .build(),
                )
            }
        }
        logger.info {
            "球球匹配开房成功: roomId=$roomId, roomNode=${selectedRoomNode.nodeId}, tierId=$tierId, humans=${batch.size}"
        }
    }

    private suspend fun isPlayerBusyInAnyRoom(playerId: Long): Boolean {
        // 1. 依次检查球球、五子棋、斗地主、麻将与捕鱼房间占用状态
        if (ballRoomRouteService.callBallRoomMgrActorQueryPlayerRoom(
                BallRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
            ).inRoom
        ) {
            return true
        }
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
        // 2. 检查 MOBA 正式对局或自定义大厅占用状态
        val mobaQuery = mobaRoomRouteService.callMobaRoomMgrActorQueryPlayerRoom(
            MobaRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(playerId).build(),
        )
        return mobaQuery.inRoom || mobaQuery.inCustomLobby
    }

    private fun failJoin(code: ErrorCode): CenterBallMatchStartAnswer {
        return CenterBallMatchStartAnswer.newBuilder()
            .setResponse(BallMatchStartResp.newBuilder().setCode(code).build())
            .build()
    }
}
