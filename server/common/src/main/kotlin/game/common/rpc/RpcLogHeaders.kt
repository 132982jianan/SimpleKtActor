package game.common.rpc

import game.common.log.CallOrigin
import io.grpc.Metadata

/*
 功能：节点间 gRPC 日志共享元数据键与方法名/服务前缀格式化辅助。
 */
object RpcLogHeaders {
    val SOURCE_ORIGIN_KEY: Metadata.Key<String> =
        Metadata.Key.of("x-source-origin", Metadata.ASCII_STRING_MARSHALLER)

    fun isIgnoredMethod(fullMethodName: String): Boolean {
        return fullMethodName.startsWith("grpc.health.") ||
            fullMethodName.startsWith("grpc.reflection.")
    }

    fun formatMethodName(fullMethodName: String): String {
        return fullMethodName.removePrefix("rpc.")
    }

    fun extractServicePrefix(fullMethodName: String): String? {
        val serviceName = formatMethodName(fullMethodName).substringBefore('/')
        if (serviceName.endsWith("RpcService")) {
            return serviceName.removeSuffix("RpcService")
        }
        return null
    }

    fun formatEndpoint(nodeName: String, shortMethodName: String): String {
        if (nodeName.isBlank() || nodeName == "-") {
            return shortMethodName
        }
        return "$nodeName.$shortMethodName"
    }

    fun currentNodeName(): String {
        return CallOrigin.currentNodeName()
    }
}
