package game.common.rpc

import game.common.actor.Actor
import game.common.coroutine.Dispatcher
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.nacos.NodeSubscriber
import game.rpc.proto.BallRoomRpcServiceGrpcKt
import game.rpc.proto.CenterRpcServiceGrpcKt
import game.rpc.proto.DaemonRpcServiceGrpcKt
import game.rpc.proto.DdzRoomRpcServiceGrpcKt
import game.rpc.proto.FishSceneRpcServiceGrpcKt
import game.rpc.proto.GameRpcServiceGrpcKt
import game.rpc.proto.GomokuRoomRpcServiceGrpcKt
import game.rpc.proto.MjRoomRpcServiceGrpcKt
import game.rpc.proto.MobaRoomRpcServiceGrpcKt
import game.rpc.proto.SlgMapRpcServiceGrpcKt
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val logger = KotlinLogging.logger {}

/**
 * 集群跨进程 gRPC 通信统一门面（结合 OC gRPC ManagedChannel 连接池与 SLM Cluster call/post 命名规范）：
 * - call: 挂起等待远端 gRPC 返回结果（带超时控制）
 * - post: 异步 fire-and-forget 投递（不阻塞调用方 Actor 协程）
 * - callAllByNodeKind / postAllByNodeKind: 同类节点全量并发调用/广播
 */
object Cluster {
    private const val DEFAULT_TIMEOUT_SEC: Long = 10L
    private const val POST_LANE_COUNT: Int = 64

    // [BUGFIX] 为 Cluster.post 引入按 (callerOrigin, kind, nodeId) 哈希分片的固定串行通道池，
    // 修复原先每次 post 直接并发 launch 导致同一发送方发往同一目标节点的异步 RPC 乱序到达的 Bug，同时避免单节点全局队头阻塞。
    private class PostLane(scope: CoroutineScope) {
        val channel = Channel<Pair<String, suspend () -> Unit>>(Channel.UNLIMITED)
        val worker = scope.launch {
            for ((origin, action) in channel) {
                withContext(CallOriginContext(origin)) {
                    action()
                }
            }
        }
    }

    // 使用独立 gRPC 调度器驱动异步出站通道，避免业务 Actor 线程池拥堵导致跨节点 RPC 投递卡顿
    private val postScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatcher.Grpc)
    private val postLanes: Array<PostLane> by lazy {
        Array(POST_LANE_COUNT) { PostLane(postScope) }
    }

    private fun enqueuePost(callerOrigin: String, kind: NodeKind, nodeId: NodeId, action: suspend () -> Unit) {
        val hash = ((callerOrigin.hashCode() * 31 + kind.ordinal) * 31 + nodeId.id) and Int.MAX_VALUE
        val lane = postLanes[hash % POST_LANE_COUNT]
        lane.channel.trySend(callerOrigin to action)
    }

    // [BUGFIX] 停服时在关闭 gRPC 连接池前等待已入队的异步 post 尽量排空（带超时），避免在途推送被直接截断。
    suspend fun shutdown(drainTimeoutMillis: Long = 3_000L) {
        val lanes = postLanes
        for (lane in lanes) {
            lane.channel.close()
        }
        withTimeoutOrNull(drainTimeoutMillis) {
            for (lane in lanes) {
                lane.worker.join()
            }
        }
        for (lane in lanes) {
            lane.worker.cancel()
        }
    }

    private val nodeKind2NodeSubscriberMap: Map<NodeKind, NodeSubscriber> by lazy {
        NodeKind.entries.associateWith { kind -> NodeSubscriber(kind) }
    }

    fun getNodeSubscriber(kind: NodeKind): NodeSubscriber {
        return nodeKind2NodeSubscriberMap.getValue(kind)
    }

    /**
     * 通用同步挂起 RPC 调用（call）。
     */
    suspend fun <S, R> call(
        kind: NodeKind,
        nodeId: NodeId,
        stubFactory: (RpcClient) -> S,
        block: suspend (S) -> R,
    ): R? {
        val rpcClient = getNodeSubscriber(kind).getRpcClient(nodeId) ?: return null
        return try {
            block(stubFactory(rpcClient))
        } catch (cancellationException: CancellationException) {
            // [BUGFIX] 修复 catch(Exception) 吞掉 CancellationException 导致协程取消被误判为 RPC 返回 null 的 Bug。
            throw cancellationException
        } catch (exception: Exception) {
            logger.warn(exception) { "Cluster.call 失败: kind=$kind, nodeId=$nodeId" }
            null
        }
    }

    /**
     * 通用异步 fire-and-forget RPC 投递（post），不阻塞当前 Actor 协程。
     */
    fun <S> post(
        kind: NodeKind,
        nodeId: NodeId,
        stubFactory: (RpcClient) -> S,
        block: suspend (S) -> Unit,
    ) {
        val rpcClient = getNodeSubscriber(kind).getRpcClient(nodeId) ?: return
        val callerOrigin = CallOrigin.currentOrInfer()
        enqueuePost(callerOrigin, kind, nodeId) {
            try {
                block(stubFactory(rpcClient))
            } catch (cancellationException: CancellationException) {
                throw cancellationException
            } catch (exception: Exception) {
                logger.warn(exception) { "Cluster.post 失败: kind=$kind, nodeId=$nodeId" }
            }
        }
    }

    /**
     * 并发调用指定 NodeKind 下的全部健康节点，汇总每个节点的成功/失败结果。
     */
    suspend fun <S, R> callAllByNodeKind(
        kind: NodeKind,
        stubFactory: (RpcClient) -> S,
        block: suspend (S) -> R,
    ): Map<NodeId, Result<R>> = coroutineScope {
        val nodeId2RpcClientMap = getNodeSubscriber(kind).getAllClients()
        nodeId2RpcClientMap.entries.map { (nodeId, rpcClient) ->
            async {
                val rpcResult = try {
                    Result.success(block(stubFactory(rpcClient)))
                } catch (cancellationException: CancellationException) {
                    // [BUGFIX] 修复并发 RPC 汇总吞掉 CancellationException 破坏结构化取消的 Bug。
                    throw cancellationException
                } catch (exception: Exception) {
                    Result.failure(exception)
                }
                nodeId to rpcResult
            }
        }.awaitAll().toMap()
    }

    /**
     * 向指定 NodeKind 下的全部健康节点异步广播（postAllByNodeKind）。
     */
    fun <S> postAllByNodeKind(
        kind: NodeKind,
        stubFactory: (RpcClient) -> S,
        block: suspend (S) -> Unit,
    ) {
        val nodeId2RpcClientMap = getNodeSubscriber(kind).getAllClients()
        val callerOrigin = CallOrigin.currentOrInfer()
        for ((nodeId, rpcClient) in nodeId2RpcClientMap) {
            enqueuePost(callerOrigin, kind, nodeId) {
                try {
                    block(stubFactory(rpcClient))
                } catch (cancellationException: CancellationException) {
                    throw cancellationException
                } catch (exception: Exception) {
                    logger.warn(exception) { "Cluster.postAllByNodeKind 失败: kind=$kind, nodeId=$nodeId" }
                }
            }
        }
    }

    // ==================== 强类型便捷 call / post API（对齐 SLM Cluster 风格） ====================

    private fun gameStub(rpcClient: RpcClient): GameRpcServiceGrpcKt.GameRpcServiceCoroutineStub {
        return GameRpcServiceGrpcKt.GameRpcServiceCoroutineStub(rpcClient.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun centerStub(rpcClient: RpcClient): CenterRpcServiceGrpcKt.CenterRpcServiceCoroutineStub {
        return CenterRpcServiceGrpcKt.CenterRpcServiceCoroutineStub(rpcClient.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun gomokuRoomStub(rpcClient: RpcClient): GomokuRoomRpcServiceGrpcKt.GomokuRoomRpcServiceCoroutineStub {
        return GomokuRoomRpcServiceGrpcKt.GomokuRoomRpcServiceCoroutineStub(rpcClient.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun ddzRoomStub(rpcClient: RpcClient): DdzRoomRpcServiceGrpcKt.DdzRoomRpcServiceCoroutineStub {
        return DdzRoomRpcServiceGrpcKt.DdzRoomRpcServiceCoroutineStub(rpcClient.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun mjRoomStub(rpcClient: RpcClient): MjRoomRpcServiceGrpcKt.MjRoomRpcServiceCoroutineStub {
        return MjRoomRpcServiceGrpcKt.MjRoomRpcServiceCoroutineStub(rpcClient.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun fishSceneStub(rpcClient: RpcClient): FishSceneRpcServiceGrpcKt.FishSceneRpcServiceCoroutineStub {
        return FishSceneRpcServiceGrpcKt.FishSceneRpcServiceCoroutineStub(rpcClient.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun mobaRoomStub(rpcClient: RpcClient): MobaRoomRpcServiceGrpcKt.MobaRoomRpcServiceCoroutineStub {
        return MobaRoomRpcServiceGrpcKt.MobaRoomRpcServiceCoroutineStub(rpcClient.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun ballRoomStub(rpcClient: RpcClient): BallRoomRpcServiceGrpcKt.BallRoomRpcServiceCoroutineStub {
        return BallRoomRpcServiceGrpcKt.BallRoomRpcServiceCoroutineStub(rpcClient.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun slgMapStub(rpcClient: RpcClient): SlgMapRpcServiceGrpcKt.SlgMapRpcServiceCoroutineStub {
        return SlgMapRpcServiceGrpcKt.SlgMapRpcServiceCoroutineStub(rpcClient.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun daemonStub(rpcClient: RpcClient): DaemonRpcServiceGrpcKt.DaemonRpcServiceCoroutineStub {
        return DaemonRpcServiceGrpcKt.DaemonRpcServiceCoroutineStub(rpcClient.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    suspend fun <R> callGame(
        gameNodeId: NodeId,
        block: suspend (GameRpcServiceGrpcKt.GameRpcServiceCoroutineStub) -> R,
    ): R? {
        return call(NodeKind.game, gameNodeId, ::gameStub, block)
    }

    fun postGame(
        gameNodeId: NodeId,
        block: suspend (GameRpcServiceGrpcKt.GameRpcServiceCoroutineStub) -> Unit,
    ) {
        post(NodeKind.game, gameNodeId, ::gameStub, block)
    }

    fun postAllGame(
        block: suspend (GameRpcServiceGrpcKt.GameRpcServiceCoroutineStub) -> Unit,
    ) {
        postAllByNodeKind(NodeKind.game, ::gameStub, block)
    }

    suspend fun <R> callCenter(
        block: suspend (CenterRpcServiceGrpcKt.CenterRpcServiceCoroutineStub) -> R,
    ): R? {
        val centerNode = NacosServiceDiscovery.chooseSingle(NodeKind.center) ?: return null
        return call(NodeKind.center, centerNode.nodeId, ::centerStub, block)
    }

    fun postCenter(
        block: suspend (CenterRpcServiceGrpcKt.CenterRpcServiceCoroutineStub) -> Unit,
    ) {
        val centerNode = NacosServiceDiscovery.chooseSingle(NodeKind.center) ?: return
        post(NodeKind.center, centerNode.nodeId, ::centerStub, block)
    }

    suspend fun <R> callGomokuRoom(
        roomNodeId: NodeId,
        block: suspend (GomokuRoomRpcServiceGrpcKt.GomokuRoomRpcServiceCoroutineStub) -> R,
    ): R? {
        return call(NodeKind.room, roomNodeId, ::gomokuRoomStub, block)
    }

    fun postGomokuRoom(
        roomNodeId: NodeId,
        block: suspend (GomokuRoomRpcServiceGrpcKt.GomokuRoomRpcServiceCoroutineStub) -> Unit,
    ) {
        post(NodeKind.room, roomNodeId, ::gomokuRoomStub, block)
    }

    suspend fun <R> callDdzRoom(
        roomNodeId: NodeId,
        block: suspend (DdzRoomRpcServiceGrpcKt.DdzRoomRpcServiceCoroutineStub) -> R,
    ): R? {
        return call(NodeKind.room, roomNodeId, ::ddzRoomStub, block)
    }

    fun postDdzRoom(
        roomNodeId: NodeId,
        block: suspend (DdzRoomRpcServiceGrpcKt.DdzRoomRpcServiceCoroutineStub) -> Unit,
    ) {
        post(NodeKind.room, roomNodeId, ::ddzRoomStub, block)
    }

    suspend fun <R> callMjRoom(
        roomNodeId: NodeId,
        block: suspend (MjRoomRpcServiceGrpcKt.MjRoomRpcServiceCoroutineStub) -> R,
    ): R? {
        return call(NodeKind.room, roomNodeId, ::mjRoomStub, block)
    }

    fun postMjRoom(
        roomNodeId: NodeId,
        block: suspend (MjRoomRpcServiceGrpcKt.MjRoomRpcServiceCoroutineStub) -> Unit,
    ) {
        post(NodeKind.room, roomNodeId, ::mjRoomStub, block)
    }

    suspend fun <R> callFishScene(
        roomNodeId: NodeId,
        block: suspend (FishSceneRpcServiceGrpcKt.FishSceneRpcServiceCoroutineStub) -> R,
    ): R? {
        return call(NodeKind.room, roomNodeId, ::fishSceneStub, block)
    }

    fun postFishScene(
        roomNodeId: NodeId,
        block: suspend (FishSceneRpcServiceGrpcKt.FishSceneRpcServiceCoroutineStub) -> Unit,
    ) {
        post(NodeKind.room, roomNodeId, ::fishSceneStub, block)
    }

    suspend fun <R> callMobaRoom(
        roomNodeId: NodeId,
        block: suspend (MobaRoomRpcServiceGrpcKt.MobaRoomRpcServiceCoroutineStub) -> R,
    ): R? {
        return call(NodeKind.room, roomNodeId, ::mobaRoomStub, block)
    }

    fun postMobaRoom(
        roomNodeId: NodeId,
        block: suspend (MobaRoomRpcServiceGrpcKt.MobaRoomRpcServiceCoroutineStub) -> Unit,
    ) {
        post(NodeKind.room, roomNodeId, ::mobaRoomStub, block)
    }

    suspend fun <R> callBallRoom(
        roomNodeId: NodeId,
        block: suspend (BallRoomRpcServiceGrpcKt.BallRoomRpcServiceCoroutineStub) -> R,
    ): R? {
        return call(NodeKind.room, roomNodeId, ::ballRoomStub, block)
    }

    fun postBallRoom(
        roomNodeId: NodeId,
        block: suspend (BallRoomRpcServiceGrpcKt.BallRoomRpcServiceCoroutineStub) -> Unit,
    ) {
        post(NodeKind.room, roomNodeId, ::ballRoomStub, block)
    }

    suspend fun <R> callSlgMap(
        slgNodeId: NodeId,
        block: suspend (SlgMapRpcServiceGrpcKt.SlgMapRpcServiceCoroutineStub) -> R,
    ): R? {
        return call(NodeKind.slg, slgNodeId, ::slgMapStub, block)
    }

    fun postSlgMap(
        slgNodeId: NodeId,
        block: suspend (SlgMapRpcServiceGrpcKt.SlgMapRpcServiceCoroutineStub) -> Unit,
    ) {
        post(NodeKind.slg, slgNodeId, ::slgMapStub, block)
    }

    suspend fun <R> callAllDaemon(
        kind: NodeKind,
        block: suspend (DaemonRpcServiceGrpcKt.DaemonRpcServiceCoroutineStub) -> R,
    ): Map<NodeId, Result<R>> {
        return callAllByNodeKind(kind, ::daemonStub, block)
    }
}
