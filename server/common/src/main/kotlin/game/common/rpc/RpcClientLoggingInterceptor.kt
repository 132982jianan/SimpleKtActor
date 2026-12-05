package game.common.rpc

import game.common.log.CallOrigin
import game.common.log.MsgLog
import io.grpc.CallOptions
import io.grpc.Channel
import io.grpc.ClientCall
import io.grpc.ClientInterceptor
import io.grpc.ForwardingClientCall
import io.grpc.ForwardingClientCallListener
import io.grpc.Metadata
import io.grpc.MethodDescriptor
import io.grpc.Status

/*
 功能：gRPC 客户端日志拦截器，附加调用方完整来源（如 game1.PlayerActor(10001)）并记录 [RPC-SEND] / [RPC-RECV] / [RPC-ERR]。
 */
class RpcClientLoggingInterceptor(
    private val targetNodeName: String,
) : ClientInterceptor {

    override fun <ReqT : Any?, RespT : Any?> interceptCall(
        method: MethodDescriptor<ReqT, RespT>,
        callOptions: CallOptions,
        next: Channel,
    ): ClientCall<ReqT, RespT> {
        val fullMethodName = method.fullMethodName
        if (RpcLogHeaders.isIgnoredMethod(fullMethodName)) {
            return next.newCall(method, callOptions)
        }

        val sourceOrigin = CallOrigin.currentOrInfer()
        val shortMethodName = RpcLogHeaders.formatMethodName(fullMethodName)
        val targetEndpoint = RpcLogHeaders.formatEndpoint(targetNodeName, shortMethodName)
        val logLevel = MsgLog.resolveRpcLogLevel(shortMethodName)
        val startNanos = System.nanoTime()

        val delegateCall = next.newCall(method, callOptions)
        return object : ForwardingClientCall.SimpleForwardingClientCall<ReqT, RespT>(delegateCall) {
            override fun start(responseListener: Listener<RespT>, headers: Metadata) {
                headers.put(RpcLogHeaders.SOURCE_ORIGIN_KEY, sourceOrigin)
                val loggingListener =
                    object : ForwardingClientCallListener.SimpleForwardingClientCallListener<RespT>(responseListener) {
                        private var lastResponseMessage: Any? = null

                        override fun onMessage(message: RespT) {
                            lastResponseMessage = message
                            super.onMessage(message)
                        }

                        override fun onClose(status: Status, trailers: Metadata) {
                            val costMillis = (System.nanoTime() - startNanos) / 1_000_000L
                            if (status.isOk) {
                                MsgLog.logRpcRecv(
                                    logLevel = logLevel,
                                    fromOrigin = targetEndpoint,
                                    toEndpoint = sourceOrigin,
                                    payload = lastResponseMessage,
                                    costMillis = costMillis,
                                )
                            } else {
                                MsgLog.logRpcError(
                                    fromOrigin = sourceOrigin,
                                    toEndpoint = targetEndpoint,
                                    costMillis = costMillis,
                                    status = status,
                                )
                            }
                            super.onClose(status, trailers)
                        }
                    }
                super.start(loggingListener, headers)
            }

            override fun sendMessage(message: ReqT) {
                MsgLog.logRpcSend(
                    logLevel = logLevel,
                    fromOrigin = sourceOrigin,
                    toEndpoint = targetEndpoint,
                    payload = message,
                    costMillis = null,
                )
                super.sendMessage(message)
            }
        }
    }
}
