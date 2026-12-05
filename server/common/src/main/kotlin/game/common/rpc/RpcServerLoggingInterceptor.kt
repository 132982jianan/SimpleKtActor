package game.common.rpc

import game.common.log.MsgLog
import io.grpc.ForwardingServerCall
import io.grpc.ForwardingServerCallListener
import io.grpc.Metadata
import io.grpc.ServerCall
import io.grpc.ServerCallHandler
import io.grpc.ServerInterceptor
import io.grpc.Status

/*
 功能：gRPC 服务端日志拦截器，解析上游来源（如 game1.PlayerActor(10001)）并记录 [RPC-RECV] / [RPC-SEND] / [RPC-ERR]。
 */
class RpcServerLoggingInterceptor : ServerInterceptor {

    override fun <ReqT : Any?, RespT : Any?> interceptCall(
        call: ServerCall<ReqT, RespT>,
        headers: Metadata,
        next: ServerCallHandler<ReqT, RespT>,
    ): ServerCall.Listener<ReqT> {
        val fullMethodName = call.methodDescriptor.fullMethodName
        if (RpcLogHeaders.isIgnoredMethod(fullMethodName)) {
            return next.startCall(call, headers)
        }

        val sourceOrigin = headers.get(RpcLogHeaders.SOURCE_ORIGIN_KEY)?.takeIf { it.isNotBlank() } ?: "-"
        val shortMethodName = RpcLogHeaders.formatMethodName(fullMethodName)
        val selfEndpoint = RpcLogHeaders.formatEndpoint(RpcLogHeaders.currentNodeName(), shortMethodName)
        val logLevel = MsgLog.resolveRpcLogLevel(shortMethodName)
        val startNanos = System.nanoTime()

        val wrappedCall = object : ForwardingServerCall.SimpleForwardingServerCall<ReqT, RespT>(call) {
            private var lastResponseMessage: Any? = null

            override fun sendMessage(message: RespT) {
                lastResponseMessage = message
                super.sendMessage(message)
            }

            override fun close(status: Status, trailers: Metadata) {
                val costMillis = (System.nanoTime() - startNanos) / 1_000_000L
                if (status.isOk) {
                    MsgLog.logRpcSend(
                        logLevel = logLevel,
                        fromOrigin = selfEndpoint,
                        toEndpoint = sourceOrigin,
                        payload = lastResponseMessage,
                        costMillis = costMillis,
                    )
                } else {
                    MsgLog.logRpcError(
                        fromOrigin = selfEndpoint,
                        toEndpoint = sourceOrigin,
                        costMillis = costMillis,
                        status = status,
                    )
                }
                super.close(status, trailers)
            }
        }

        val delegateListener = next.startCall(wrappedCall, headers)
        return object : ForwardingServerCallListener.SimpleForwardingServerCallListener<ReqT>(delegateListener) {
            override fun onMessage(message: ReqT) {
                MsgLog.logRpcRecv(
                    logLevel = logLevel,
                    fromOrigin = sourceOrigin,
                    toEndpoint = selfEndpoint,
                    payload = message,
                    costMillis = null,
                )
                super.onMessage(message)
            }
        }
    }
}
