package game.common

import game.common.config.ConfigLoader
import game.common.config.NetConfig
import game.common.constant.PackageConstant
import game.common.context.NodeContext
import game.common.coroutine.Dispatcher
import game.common.log.Log4j2
import game.common.modules.config.ConfigService
import game.common.modules.gameTime.GameTimeService
import game.common.modules.sector.SectorService
import game.common.mongo.Db
import game.common.mongo.GlobalDb
import game.common.mongo.Mongo
import game.common.nacos.NacosClient
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeInfo
import game.common.nacos.NodeKind
import game.common.redis.RedisManager
import game.common.rpc.Cluster
import game.common.rpc.RpcClient
import game.common.service.ServiceLifecycle
import game.common.service.SingletonFactory
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：全节点公共启动与停机基座，负责 SingletonFactory 依赖装配、基础设施初始化与优雅停机。
 */
object CommonStart {
    private val redisManager: RedisManager
        get() = SingletonFactory.getInst(RedisManager::class.java)

    // 启动基座日志
    private val logger = KotlinLogging.logger {}

    // 集群网络端口配置
    lateinit var netConfig: NetConfig
        private set

    // 当前节点自身元信息（统一委托至 NodeContext）
    val selfNodeInfo: NodeInfo
        get() = NodeContext.selfNodeInfo

    private var startedRedisManager: RedisManager? = null

    // 公共配置领域入口
    private val configService: ConfigService
        get() = SingletonFactory.getInst(ConfigService::class.java)

    // 公共分布式时间领域入口
    private val gameTimeService: GameTimeService
        get() = SingletonFactory.getInst(GameTimeService::class.java)

    // 多区服元数据领域入口
    private val sectorService: SectorService
        get() = SingletonFactory.getInst(SectorService::class.java)

    /*
     功能：初始化 SingletonFactory 单例依赖、日志、Nacos、Luban 配置、MongoDB、Redis、分布式时钟与服务发现。
     */
    suspend fun start(
        kind: NodeKind,
        nodeId: NodeId,

        // 额外需要扫描的包
        vararg servicePackages: String,
    ): NodeInfo {
        // step1: 写入统一节点上下文标识，并按节点类型和编号重配 Log4j2 日志文件
        NodeContext.initIdentity(kind, nodeId)
        val processName = NodeContext.processName
        Log4j2.reconfigure(processName)
        logger.info { "开始启动公共基础设施: process=$processName" }

        // step2: 扫描并装配公共组件与本节点业务单例（SingletonFactory）
        ServiceLifecycle.init(PackageConstant.COMMON_SERVICES, *servicePackages)

        // step3: 初始化 Nacos 客户端并等待服务就绪
        NacosClient.init()

        // step4: 加载 Luban 业务配置与网络端口配置，构建并写入本节点元信息
        configService.load()
        netConfig = ConfigLoader.load<NetConfig>("net")
        val localNodeInfo = NodeInfo.createLocal(kind, nodeId, netConfig)
        NodeContext.initNodeInfo(localNodeInfo)

        // step5: 初始化 MongoDB 客户端与业务集合
        Mongo.init()
        Db.start()

        // step6: 初始化 Redis 连接并恢复分布式逻辑时钟偏移
        startedRedisManager = redisManager
        redisManager.init()
        gameTimeService.loadOffset()

        // step7: 加载全局 ID 分区码（首次启动按游戏日期写入）并幂等补齐默认多区服（至少 3 服）
        GlobalDb.load()
        sectorService.ensureDefaultSectors()

        // step8: 拉取全集群节点初始快照并订阅 Nacos 服务变更
        NacosServiceDiscovery.start(NodeKind.entries)

        // step9: 触发全部单例组件的 onAfterInit 启动后生命周期钩子
        ServiceLifecycle.start()

        logger.info {
            "公共基础设施启动完成: process=$processName, rpc=${selfNodeInfo.privateIp}:${selfNodeInfo.privateRpcPort}"
        }
        return selfNodeInfo
    }

    /*
     功能：按逆序优雅关闭业务单例、服务注册、RPC 连接池、Redis、MongoDB、Nacos 与协程调度器。
     */
    suspend fun stop() {
        // [BUGFIX] 修复原停服流程缺少异常隔离的 Bug：此前 ServiceLifecycle.shutdown() 若任一组件抛异常会直接向上抛出，
        // 导致后续 RpcClient、Redis、MongoDB、Nacos 与 Dispatcher 全部跳过关闭；同时补充排空 Cluster.post 队列。
        runStopStep("注销 Nacos 当前节点") {
            NacosClient.deregisterCurrentNode()
        }
        runStopStep("关闭全部单例组件") {
            ServiceLifecycle.shutdown()
        }
        runStopStep("排空并关闭 Cluster 异步投递队列") {
            Cluster.shutdown()
        }
        runStopStep("关闭节点间 gRPC 客户端连接池") {
            RpcClient.closeAll()
        }
        runStopStep("关闭 Redis 连接") {
            startedRedisManager?.shutdown()
            startedRedisManager = null
        }
        runStopStep("关闭 MongoDB 连接") {
            Mongo.close()
        }
        runStopStep("关闭 Nacos 客户端") {
            NacosClient.shutdown()
        }
        runStopStep("关闭公共协程调度器") {
            Dispatcher.shutdown()
        }

        logger.info { "公共基础设施已优雅关闭" }
    }

    private suspend fun runStopStep(stepName: String, action: suspend () -> Unit) {
        try {
            action()
        } catch (exception: Throwable) {
            logger.error(exception) { "停机步骤执行异常（已隔离以继续后续资源释放）: $stepName" }
        }
    }
}
