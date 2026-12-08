package game.common.nacos

import com.alibaba.nacos.api.NacosFactory
import com.alibaba.nacos.api.PropertyKeyConst
import com.alibaba.nacos.api.config.ConfigService
import com.alibaba.nacos.api.exception.NacosException
import com.alibaba.nacos.api.naming.NamingService
import game.common.config.ConfigLoader
import game.common.config.NacosConfig
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Properties
import java.util.concurrent.atomic.AtomicReference

private val logger = KotlinLogging.logger {}

/**
 * Nacos 3.1.0 客户端管理：封装 NamingService 与 ConfigService，负责当前节点注册与优雅下线。
 */
object NacosClient {
    private const val STARTUP_RETRY_MILLIS = 5_000L
    private const val CONNECT_TIMEOUT_MILLIS = 1_000

    lateinit var config: NacosConfig
        private set

    var namingService: NamingService? = null
        private set

    var configService: ConfigService? = null
        private set

    // [BUGFIX] 使用 AtomicReference 管理当前注册节点，确保 deregisterCurrentNode 幂等执行，
    // 修复原先 *Start.stop() -> CommonStart.stop() -> NacosClient.shutdown() 连续向 Nacos 重复注销 3 次的 Bug。
    private val currentNodeRef = AtomicReference<NodeInfo?>(null)

    val currentNode: NodeInfo?
        get() = currentNodeRef.get()

    suspend fun init() {
        config = ConfigLoader.loadLocal<NacosConfig>("nacos").withEnvOverrides()
        // 容器尚未启动时 DNS 记录也可能不存在，此时创建 SDK 会导致 gRPC 反复输出解析异常。
        awaitStartup("连接 ${config.serverAddr()}") {
            try {
                Socket().use { it.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MILLIS) }
            } catch (_: IOException) {
                null
            }
        }
        val props = Properties().apply {
            setProperty(PropertyKeyConst.SERVER_ADDR, config.serverAddr())
            setProperty(PropertyKeyConst.NAMESPACE, config.namespace)
            if (config.username.isNotBlank()) {
                setProperty(PropertyKeyConst.USERNAME, config.username)
            }
            if (config.password.isNotBlank()) {
                setProperty(PropertyKeyConst.PASSWORD, config.password)
            }
        }
        val naming = awaitStartup("创建注册客户端") { NacosFactory.createNamingService(props) }
        namingService = naming
        val configs = awaitStartup("创建配置客户端") { NacosFactory.createConfigService(props) }
        configService = configs
        awaitStartup("等待配置和注册服务") {
            if (configs.serverStatus == "UP" && naming.serverStatus == "UP") {
                Unit
            } else {
                null
            }
        }
        logger.info { "Nacos 已就绪，继续启动: serverAddr=${config.serverAddr()}, group=${config.group}" }
    }

    // 空结果表示尚未就绪。只重试 SDK 的连接断开错误，权限和参数错误仍交给启动入口处理。
    internal suspend fun <T : Any> awaitStartup(operation: String, attempt: () -> T?): T {
        while (true) {
            try {
                val result = runInterruptible(Dispatchers.IO) { attempt() }
                if (result != null) {
                    return result
                }
            } catch (ex: NacosException) {
                if (ex.errCode != NacosException.CLIENT_DISCONNECT) {
                    throw ex
                }
            }
            logger.info { "Nacos 尚未就绪，5 秒后重试（$operation）" }
            delay(STARTUP_RETRY_MILLIS)
        }
    }

    suspend fun registerCurrentNode(nodeInfo: NodeInfo) {
        val naming = namingService ?: throw IllegalStateException("Nacos NamingService 未初始化")
        awaitStartup("注册节点 ${nodeInfo.processName}") {
            naming.registerInstance(nodeInfo.kind.name, config.group, nodeInfo.toNacosInstance())
        }
        currentNodeRef.set(nodeInfo)
        logger.info {
            "Nacos 节点注册成功: kind=${nodeInfo.kind}, nodeId=${nodeInfo.nodeId}, " +
                "rpc=${nodeInfo.privateIp}:${nodeInfo.privateRpcPort}, public=${nodeInfo.publicIp}, " +
                "publicWsPort=${nodeInfo.publicWsPort}, publicHttpPort=${nodeInfo.publicHttpPort}"
        }
    }

    fun deregisterCurrentNode() {
        val node = currentNodeRef.getAndSet(null) ?: return
        val naming = namingService ?: return
        try {
            naming.deregisterInstance(node.kind.name, config.group, node.toNacosInstance())
            logger.info { "Nacos 节点已注销: kind=${node.kind}, nodeId=${node.nodeId}" }
        } catch (ex: Exception) {
            logger.warn(ex) { "Nacos 节点注销失败: ${node.processName}" }
        }
    }

    fun tryGetConfig(dataId: String): String? {
        val svc = configService ?: return null
        return try {
            svc.getConfig(dataId, config.group, 3000L)
        } catch (ex: Exception) {
            logger.debug(ex) { "拉取 Nacos 远程配置失败（将使用本地配置）: dataId=$dataId" }
            null
        }
    }

    fun tryPublishDefaultConfig(dataId: String, content: String) {
        val svc = configService ?: return
        try {
            val existingConfigContent = svc.getConfig(dataId, config.group, 2000L)
            if (existingConfigContent.isNullOrBlank()) {
                svc.publishConfig(dataId, config.group, content, "yaml")
            }
        } catch (ex: Exception) {
            logger.debug(ex) { "发布默认配置到 Nacos 失败（可忽略）: dataId=$dataId" }
        }
    }

    fun shutdown() {
        // 在关闭客户端之前注销本节点。
        deregisterCurrentNode()

        // 释放服务注册与发现客户端。
        try {
            namingService?.shutDown()
        } catch (ex: Exception) {
            logger.warn(ex) { "关闭 Nacos NamingService 异常" }
        }

        // 释放配置客户端。
        try {
            configService?.shutDown()
        } catch (ex: Exception) {
            logger.warn(ex) { "关闭 Nacos ConfigService 异常" }
        }
    }
}
