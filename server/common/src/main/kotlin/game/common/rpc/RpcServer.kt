package game.common.rpc

import game.common.actor.Actor
import game.common.coroutine.Dispatcher
import game.common.log.CallOriginContext
import game.common.service.SingletonFactory
import io.github.oshai.kotlinlogging.KotlinLogging
import io.grpc.Metadata
import io.grpc.Server
import io.grpc.ServerBuilder
import io.grpc.ServerCall
import io.grpc.ServerCallHandler
import io.grpc.ServerInterceptor
import io.grpc.Status
import io.grpc.health.v1.HealthCheckResponse
import io.grpc.kotlin.AbstractCoroutineServerImpl
import io.grpc.kotlin.CoroutineContextServerInterceptor
import io.grpc.protobuf.services.HealthStatusManager
import io.grpc.protobuf.services.ProtoReflectionService
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.delay

private val logger = KotlinLogging.logger {}

/**
 * OC 风格 gRPC 服务端封装：
 * 集成 AbstractCoroutineServerImpl + HealthStatusManager + ProtoReflectionService + 协程调度拦截器 + 就绪开关。
 */
class RpcServer(
    val port: Int,
    vararg services: AbstractCoroutineServerImpl,
    maxInboundMessageSize: Int = 16 * 1024 * 1024,
) {
    private val daemonRpcImpl: DaemonRpcImpl
        get() = SingletonFactory.getInst(DaemonRpcImpl::class.java)

    private val serverReady = AtomicBoolean(false)
    private val healthStatusManager = HealthStatusManager()
    private val grpcServer: Server

    init {
        val serverBuilder = ServerBuilder.forPort(port)
            .executor(Dispatcher.actorExecutor)
            .maxInboundMessageSize(maxInboundMessageSize)
            .intercept(object : CoroutineContextServerInterceptor() {
                override fun coroutineContext(call: ServerCall<*, *>, headers: Metadata): CoroutineContext {
                    val sourceOrigin = headers.get(RpcLogHeaders.SOURCE_ORIGIN_KEY)?.takeIf { it.isNotBlank() }
                    val servicePrefix = RpcLogHeaders.extractServicePrefix(call.methodDescriptor.fullMethodName)
                    if (sourceOrigin != null) {
                        return Dispatcher.Actor + CallOriginContext(sourceOrigin, servicePrefix)
                    }
                    return Dispatcher.Actor
                }
            })
            .intercept(object : ServerInterceptor {
                override fun <ReqT : Any?, RespT : Any?> interceptCall(
                    call: ServerCall<ReqT, RespT>,
                    headers: Metadata,
                    next: ServerCallHandler<ReqT, RespT>,
                ): ServerCall.Listener<ReqT> {
                    val serviceName = call.methodDescriptor.serviceName ?: ""
                    val isHealthOrReflection = serviceName.startsWith("grpc.health") ||
                        serviceName.startsWith("grpc.reflection")
                    if (!serverReady.get() && !isHealthOrReflection) {
                        call.close(Status.UNAVAILABLE.withDescription("Node is not ready yet"), Metadata())
                        return object : ServerCall.Listener<ReqT>() {}
                    }
                    return next.startCall(call, headers)
                }
            })
            .intercept(RpcServerLoggingInterceptor())
            .addService(healthStatusManager.healthService)
            .addService(@Suppress("DEPRECATION") ProtoReflectionService.newInstance())
            .addService(daemonRpcImpl)

        for (service in services) {
            serverBuilder.addService(service)
        }
        grpcServer = serverBuilder.build()
    }

    fun start() {
        healthStatusManager.setStatus(HealthStatusManager.SERVICE_NAME_ALL_SERVICES, HealthCheckResponse.ServingStatus.NOT_SERVING)
        grpcServer.start()
        logger.info { "gRPC Server 已启动监听端口: $port" }
    }

    fun markReady() {
        serverReady.set(true)
        healthStatusManager.setStatus(HealthStatusManager.SERVICE_NAME_ALL_SERVICES, HealthCheckResponse.ServingStatus.SERVING)
        logger.info { "gRPC Server 已标记为 READY（端口 $port）" }
    }

    fun markNotReady() {
        serverReady.set(false)
        healthStatusManager.setStatus(HealthStatusManager.SERVICE_NAME_ALL_SERVICES, HealthCheckResponse.ServingStatus.NOT_SERVING)
    }

    suspend fun stop() {
        // 将健康状态设为不可服务。
        markNotReady()
        healthStatusManager.enterTerminalState()

        // 停止接收新调用，给进行中的 RPC 最多 5 秒完成。
        grpcServer.shutdown()
        val deadline = System.currentTimeMillis() + 5_000L
        while (!grpcServer.isTerminated && System.currentTimeMillis() < deadline) {
            delay(20)
        }

        // 宽限期结束后强制关闭仍未终止的服务。
        if (!grpcServer.isTerminated) {
            grpcServer.shutdownNow()
        }

        logger.info { "gRPC Server 已停止（端口 $port）" }
    }
}
