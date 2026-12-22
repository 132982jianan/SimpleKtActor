package game.common.rpc

import game.common.log.CallOrigin
import io.grpc.Metadata

/*
 功能：节点间 gRPC 日志共享元数据键与方法名/服务前缀格式化辅助。
 */
object RpcLogHeaders {
    val SOURCE_ORIGIN_KEY: Metadata.Key<String> =
        Metadata.Key.of("x-source-origin", Metadata.ASCII_STRING_MARSHALLER)

    /*
     功能：判断指定 gRPC 方法是否属于健康检查或反射等无需记日志的方法。
     */
    fun isIgnoredMethod(fullMethodName: String): Boolean {
        return fullMethodName.startsWith("grpc.health.") ||
            fullMethodName.startsWith("grpc.reflection.")
    }

    /*
     功能：移除包名前缀以格式化 gRPC 方法名。
     */
    fun formatMethodName(fullMethodName: String): String {
        return fullMethodName.removePrefix("rpc.")
    }

    /*
     功能：从完整 gRPC 方法名中提取去掉 RpcService 后缀的服务名前缀。
     */
    fun extractServicePrefix(fullMethodName: String): String? {
        val serviceName = formatMethodName(fullMethodName).substringBefore('/')
        if (serviceName.endsWith("RpcService")) {
            return serviceName.removeSuffix("RpcService")
        }
        return null
    }

    /*
     功能：拼接节点名与短方法名用于日志端点展示。
     */
    fun formatEndpoint(nodeName: String, shortMethodName: String): String {
        if (nodeName.isBlank() || nodeName == "-") {
            return shortMethodName
        }
        return "$nodeName.$shortMethodName"
    }

    /*
     功能：获取当前节点的格式化名称。
     */
    fun currentNodeName(): String {
        return CallOrigin.currentNodeName()
    }
}
