package game.slg

import game.common.CommonStart
import game.common.constant.PackageConstant
import game.common.coroutine.Dispatcher
import game.common.lifecycle.IServerStart
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.nacos.NacosClient
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import java.util.concurrent.atomic.AtomicReference
import game.common.rpc.Cluster
import game.common.rpc.RpcServer
import game.common.service.SingletonFactory
import game.rpc.proto.CenterSlgRegisterMapNodeAsk
import game.slg.modules.rpc.SlgMapRpcImpl
import game.slg.modules.world.SlgWorldService
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 功能：SLG 大地图独立进程唯一启动类（支持一服一图与独立跨服 KvK 战场图，含起服在途部队补偿恢复与停服优雅全量刷盘）。
 */
object SlgStart : IServerStart {
    private val logger = KotlinLogging.logger {}
    private val heartbeatScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)

    override val kind: NodeKind = NodeKind.slg

    @Volatile
    private var configuredMapId: Int = 0

    private var rpcServer: RpcServer? = null
    private var registerJob: Job? = null
    private var registeredMapId: Int = 0
    private var registeredSlgNodeId: Int = 0
    private val lastRegisteredCenterStartRef = AtomicReference<Long?>(null)

    private val slgWorldService: SlgWorldService
        get() = SingletonFactory.getInst(SlgWorldService::class.java)

    private val slgMapRpcImpl: SlgMapRpcImpl
        get() = SingletonFactory.getInst(SlgMapRpcImpl::class.java)

    /*
     功能：配置本 SLG 进程承载的大地图 ID（由 Application 解析 --map-id 注入；0 时按 nodeId 默认映射）。
     */
    fun configureMapId(mapId: Int) {
        configuredMapId = mapId
    }

    override suspend fun start(nodeId: NodeId) {
        val envMapId = System.getenv("SLG_MAP_ID")?.trim()?.toIntOrNull() ?: 0
        val targetMapId = when {
            configuredMapId > 0 -> configuredMapId
            envMapId > 0 -> envMapId
            else -> nodeId.id
        }
        // Step 1: 初始化公共基础设施、MongoDB/Redis/Luban 与 SLG 域组件
        val nodeInfo = CommonStart.start(
            kind = NodeKind.slg,
            nodeId = nodeId,
            PackageConstant.SLG_SERVICES,
        )

        // Step 2: 启动 SLG 大地图 gRPC 服务（暂不标 ready，待起服恢复全部 36 个 Region 后才对外放量）
        val startedRpcServer = RpcServer(nodeInfo.privateRpcPort, slgMapRpcImpl)
        startedRpcServer.start()
        rpcServer = startedRpcServer

        // Step 3: 执行大地图启动恢复补偿与 36 个 100×100 分块初始化
        withContext(CallOriginContext(CallOrigin.formatComponent("SlgStart.initWorld"))) {
            slgWorldService.initWorld(targetMapId)
        }

        // Step 4: 标记 gRPC 就绪并向 Nacos 注册本 SLG 节点
        startedRpcServer.markReady()
        NacosClient.registerCurrentNode(nodeInfo)

        // Step 5: 启动时向 Center 注册一次 mapId -> slgNodeId，并仅在 Center 重启（Nacos startInstant 变化）时自动补注册
        registeredMapId = targetMapId
        registeredSlgNodeId = nodeId.id
        lastRegisteredCenterStartRef.set(null)
        triggerRegisterToCenter(targetMapId, nodeId.id)
        NacosServiceDiscovery.subscribe(NodeKind.center) {
            val centerStart = NacosServiceDiscovery.chooseSingle(NodeKind.center)?.startInstant
            if (centerStart != null && lastRegisteredCenterStartRef.get() != centerStart) {
                triggerRegisterToCenter(targetMapId, nodeId.id)
            }
        }

        logger.info {
            "SLG 大地图节点启动完成: process=${nodeInfo.processName}, mapId=$targetMapId, rpcPort=${nodeInfo.privateRpcPort}"
        }
    }

    override suspend fun stop() {
        try {
            registerJob?.cancel()
            registerJob = null

            // Step 1: 通知 Center 注销路由并从 Nacos 注销，停止新流量进入
            if (registeredMapId > 0 && registeredSlgNodeId > 0) {
                runCatching {
                    Cluster.callCenter { centerStub ->
                        centerStub.slgRegisterMapNode(
                            CenterSlgRegisterMapNodeAsk.newBuilder()
                                .setMapId(registeredMapId)
                                .setSlgNodeId(registeredSlgNodeId)
                                .setUnregister(true)
                                .build(),
                        )
                    }
                }
            }
            NacosClient.deregisterCurrentNode()

            // Step 2: 执行五步优雅停服保护（禁派兵 -> 解散集结 -> 战斗休战 -> 36 Region 全量刷盘 MongoDB）
            withContext(CallOriginContext(CallOrigin.formatComponent("SlgStart.stop"))) {
                runCatching {
                    slgWorldService.shutdownWorld("SLG 节点优雅停服")
                }.onFailure { exception ->
                    logger.error(exception) { "SLG 停服全量刷盘异常" }
                }
            }

            // Step 3: 排空在途跨服推送并关闭 gRPC 服务
            Cluster.shutdown()
            rpcServer?.stop()
            rpcServer = null
        } finally {
            CommonStart.stop()
        }
    }

    private fun triggerRegisterToCenter(mapId: Int, slgNodeId: Int) {
        registerJob?.cancel()
        registerJob = heartbeatScope.launch {
            while (isActive) {
                val centerStart = NacosServiceDiscovery.chooseSingle(NodeKind.center)?.startInstant
                val registerAnswer = runCatching {
                    Cluster.callCenter { centerStub ->
                        centerStub.slgRegisterMapNode(
                            CenterSlgRegisterMapNodeAsk.newBuilder()
                                .setMapId(mapId)
                                .setSlgNodeId(slgNodeId)
                                .setUnregister(false)
                                .build(),
                        )
                    }
                }.getOrNull()
                if (registerAnswer != null && registerAnswer.ok) {
                    lastRegisteredCenterStartRef.set(centerStart)
                    logger.info { "SLG 地图路由已注册至 Center: mapId=$mapId -> slgNodeId=$slgNodeId" }
                    break
                }
                delay(2_000L)
            }
        }
    }
}
