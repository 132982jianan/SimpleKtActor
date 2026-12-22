package game.common.rpc

import game.common.context.NodeContext
import game.common.modules.config.ConfigService
import game.common.modules.gameTime.GameTimeService
import game.common.nacos.NacosClient
import game.common.nacos.NodeInfo
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.rpc.proto.DaemonNodeStatusAnswer
import game.rpc.proto.DaemonNodeStatusAsk
import game.rpc.proto.DaemonReloadConfigAnswer
import game.rpc.proto.DaemonReloadConfigAsk
import game.rpc.proto.DaemonRpcServiceGrpcKt
import game.rpc.proto.DaemonUpdateGameTimeAnswer
import game.rpc.proto.DaemonUpdateGameTimeAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException

/*
 功能：全节点通用运维 gRPC 实现，自动挂载到每个节点的 RpcServer，经 SingletonFactory 调用业务服务。
 */
class DaemonRpcImpl : DaemonRpcServiceGrpcKt.DaemonRpcServiceCoroutineImplBase(), IService {
    private val gameTimeService: GameTimeService
        get() = SingletonFactory.getInst(GameTimeService::class.java)

    private val configService: ConfigService
        get() = SingletonFactory.getInst(ConfigService::class.java)

    companion object {
        // 模块日志
        private val logger = KotlinLogging.logger {}
    }

    private fun currentNodeInfo(): NodeInfo? {
        return if (NodeContext.isNodeInfoInitialized()) {
            NodeContext.selfNodeInfo
        } else {
            NacosClient.currentNode
        }
    }

    /*
     功能：受理 Insight 广播的分布式逻辑时间偏移同步或重置请求，更新本节点逻辑时钟。
     */
    override suspend fun updateGameTime(request: DaemonUpdateGameTimeAsk): DaemonUpdateGameTimeAnswer {
        // 1. 获取当前节点信息并向本机时钟应用目标时间偏移
        val node = currentNodeInfo()
        val applied = gameTimeService.applyNodeOffset(request.offsetMillis, request.forceReset)
        logger.info {
            "收到分布式时间同步: node=${node?.processName}, targetOffset=${request.offsetMillis}, " +
                "forceReset=${request.forceReset}, applied=$applied, dayKey=${GameClock.currentDayKey()}"
        }
        // 2. 组装当前节点生效状态与最新逻辑时间返回
        return DaemonUpdateGameTimeAnswer.newBuilder()
            .setNodeKind(node?.kind?.name ?: "unknown")
            .setNodeId(node?.nodeId?.id ?: 0)
            .setApplied(applied)
            .setCurrentOffsetMillis(GameClock.gmTimeOffsetMillis())
            .setCurrentGameTimeMillis(GameClock.nowMillis())
            .setMessage(if (applied) "OK" else "拒绝时间回退")
            .build()
    }

    /*
     功能：采集并返回本节点的运行进程名、逻辑时间偏移与 JVM 内存巡检状态。
     */
    override suspend fun nodeStatus(request: DaemonNodeStatusAsk): DaemonNodeStatusAnswer {
        // 1. 采集当前节点身份与 JVM 堆内存使用指标
        val node = currentNodeInfo()
        val runtime = Runtime.getRuntime()
        val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)
        val maxMb = runtime.maxMemory() / (1024L * 1024L)
        // 2. 组装节点进程信息、逻辑时钟与硬件资源指标返回
        return DaemonNodeStatusAnswer.newBuilder()
            .setNodeKind(node?.kind?.name ?: "unknown")
            .setNodeId(node?.nodeId?.id ?: 0)
            .setProcessName(node?.processName ?: "unknown")
            .setStartInstant(node?.startInstant ?: 0L)
            .setSystemTimeMillis(GameClock.systemNowMillis())
            .setGameTimeMillis(GameClock.nowMillis())
            .setOffsetMillis(GameClock.gmTimeOffsetMillis())
            .setUsedMemoryMb(usedMb)
            .setMaxMemoryMb(maxMb)
            .setAvailableProcessors(runtime.availableProcessors())
            .build()
    }

    /*
     功能：受理 Insight 广播的 Luban 全局策划配置热重载请求并返回执行结果。
     */
    override suspend fun reloadConfig(request: DaemonReloadConfigAsk): DaemonReloadConfigAnswer {
        // 1. 获取当前节点信息并触发本节点 Luban 配置热重载
        val node = currentNodeInfo()
        return try {
            configService.reload()
            DaemonReloadConfigAnswer.newBuilder()
                .setNodeKind(node?.kind?.name ?: "unknown")
                .setNodeId(node?.nodeId?.id ?: 0)
                .setOk(true)
                .setMessage("配置重载成功")
                .build()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            // 2. 捕获业务异常并返回失败原因（保留协程取消传播）
            logger.error(ex) { "热重载 Luban 全局配置失败" }
            DaemonReloadConfigAnswer.newBuilder()
                .setNodeKind(node?.kind?.name ?: "unknown")
                .setNodeId(node?.nodeId?.id ?: 0)
                .setOk(false)
                .setMessage(ex.message ?: "配置重载失败")
                .build()
        }
    }
}
