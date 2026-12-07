package game.common.rpc

import game.common.coroutine.Dispatcher
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.nacos.NodeSubscriber
import game.rpc.proto.CenterRpcServiceGrpcKt
import game.rpc.proto.DaemonRpcServiceGrpcKt
import game.rpc.proto.DdzRoomRpcServiceGrpcKt
import game.rpc.proto.FishSceneRpcServiceGrpcKt
import game.rpc.proto.GameRpcServiceGrpcKt
import game.rpc.proto.GomokuRoomRpcServiceGrpcKt
import game.rpc.proto.MjRoomRpcServiceGrpcKt
import game.rpc.proto.MobaRoomRpcServiceGrpcKt
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * 集群跨进程 gRPC 通信统一门面（结合 OC gRPC ManagedChannel 连接池与 SLM Cluster call/post 命名规范）：
 * - call: 挂起等待远端 gRPC 返回结果（带超时控制）
 * - post: 异步 fire-and-forget 投递（不阻塞调用方 Actor 协程）
 * - callAllByNodeKind / postAllByNodeKind: 同类节点全量并发调用/广播
 */
object Cluster {
    private const val DEFAULT_TIMEOUT_SEC: Long = 10L
    private val postScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)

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
        val client = getNodeSubscriber(kind).getRpcClient(nodeId) ?: return null
        return try {
            block(stubFactory(client))
        } catch (ex: Exception) {
            logger.warn(ex) { "Cluster.call 失败: kind=$kind, nodeId=$nodeId" }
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
        val client = getNodeSubscriber(kind).getRpcClient(nodeId) ?: return
        val callerOrigin = CallOrigin.currentOrInfer()
        postScope.launch(CallOriginContext(callerOrigin)) {
            try {
                block(stubFactory(client))
            } catch (ex: Exception) {
                logger.warn(ex) { "Cluster.post 失败: kind=$kind, nodeId=$nodeId" }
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
        nodeId2RpcClientMap.entries.map { (nodeId, client) ->
            async {
                val rpcResult = try {
                    Result.success(block(stubFactory(client)))
                } catch (ex: Exception) {
                    Result.failure(ex)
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
        for ((nodeId, client) in nodeId2RpcClientMap) {
            postScope.launch(CallOriginContext(callerOrigin)) {
                try {
                    block(stubFactory(client))
                } catch (ex: Exception) {
                    logger.warn(ex) { "Cluster.postAllByNodeKind 失败: kind=$kind, nodeId=$nodeId" }
                }
            }
        }
    }

    // ==================== 强类型便捷 call / post API（对齐 SLM Cluster 风格） ====================

    private fun gameStub(client: RpcClient): GameRpcServiceGrpcKt.GameRpcServiceCoroutineStub {
        return GameRpcServiceGrpcKt.GameRpcServiceCoroutineStub(client.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun centerStub(client: RpcClient): CenterRpcServiceGrpcKt.CenterRpcServiceCoroutineStub {
        return CenterRpcServiceGrpcKt.CenterRpcServiceCoroutineStub(client.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun gomokuRoomStub(client: RpcClient): GomokuRoomRpcServiceGrpcKt.GomokuRoomRpcServiceCoroutineStub {
        return GomokuRoomRpcServiceGrpcKt.GomokuRoomRpcServiceCoroutineStub(client.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun ddzRoomStub(client: RpcClient): DdzRoomRpcServiceGrpcKt.DdzRoomRpcServiceCoroutineStub {
        return DdzRoomRpcServiceGrpcKt.DdzRoomRpcServiceCoroutineStub(client.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun mjRoomStub(client: RpcClient): MjRoomRpcServiceGrpcKt.MjRoomRpcServiceCoroutineStub {
        return MjRoomRpcServiceGrpcKt.MjRoomRpcServiceCoroutineStub(client.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun fishSceneStub(client: RpcClient): FishSceneRpcServiceGrpcKt.FishSceneRpcServiceCoroutineStub {
        return FishSceneRpcServiceGrpcKt.FishSceneRpcServiceCoroutineStub(client.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun mobaRoomStub(client: RpcClient): MobaRoomRpcServiceGrpcKt.MobaRoomRpcServiceCoroutineStub {
        return MobaRoomRpcServiceGrpcKt.MobaRoomRpcServiceCoroutineStub(client.channel)
            .withDeadlineAfter(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)
    }

    private fun daemonStub(client: RpcClient): DaemonRpcServiceGrpcKt.DaemonRpcServiceCoroutineStub {
        return DaemonRpcServiceGrpcKt.DaemonRpcServiceCoroutineStub(client.channel)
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

    suspend fun <R> callAllDaemon(
        kind: NodeKind,
        block: suspend (DaemonRpcServiceGrpcKt.DaemonRpcServiceCoroutineStub) -> R,
    ): Map<NodeId, Result<R>> {
        return callAllByNodeKind(kind, ::daemonStub, block)
    }
}
