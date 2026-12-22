package game.common.log

import game.common.actor.Actor
import com.google.protobuf.ByteString
import com.google.protobuf.Message
import com.google.protobuf.MessageLite
import com.google.protobuf.MessageOrBuilder
import game.common.proto.ClientMsgProtocol
import game.common.proto.ProtoJson
import game.proto.MsgId
import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import io.grpc.Status

/*
 功能：统一的客户端协议收发（[RECV]/[SEND]）、HTTP 接口（[HTTP]/[HTTP-ERR]）、节点间 gRPC（[RPC-SEND]/[RPC-RECV]/[RPC-ERR]）与 Actor 流向（[ACTOR-RECV]/[ACTOR-SEND]）日志工具。
 */
object MsgLog {
    private const val EMPTY_IDENTITY: String = "-"
    private const val MAX_DETAIL_LOG_BYTES: Int = 4096

    private val clientMsgLogger: KLogger = KotlinLogging.logger("ClientMsg")
    private val httpMsgLogger: KLogger = KotlinLogging.logger("HttpMsg")
    private val rpcMsgLogger: KLogger = KotlinLogging.logger("RpcMsg")
    private val actorMsgLogger: KLogger = KotlinLogging.logger("ActorMsg")

    fun resolveClientMsgLogLevel(msgId: MsgId): Level {
        return when (msgId) {
            MsgId.MsgHeartBeatReq,
            MsgId.MsgHeartBeatResp,
            MsgId.MsgNone,
            MsgId.UNRECOGNIZED,
            -> Level.TRACE
            else -> Level.INFO
        }
    }

    fun resolveRpcLogLevel(shortMethodName: String): Level {
        return when (shortMethodName) {
            "DaemonRpcService/NodeStatus" -> Level.DEBUG
            else -> Level.INFO
        }
    }

    fun resolveActorLogLevel(protoName: String): Level {
        return when (protoName) {
            "SessionClientMsgAsk",
            "GameClientMsgAsk",
            "PlayerClientMsgAsk",
            "SessionPushAsk",
            -> Level.TRACE
            "SessionConnectedAsk",
            "SessionDisconnectedAsk",
            "PlayerSaveProfileAsk",
            -> Level.DEBUG
            else -> Level.INFO
        }
    }

    fun logClientRecv(
        accountId: String?,
        playerId: Long?,
        msgId: MsgId,
        message: Message,
        bodySize: Int = message.serializedSize,
    ) {
        val logLevel = resolveClientMsgLogLevel(msgId)
        if (!clientMsgLogger.isLoggingEnabledFor(logLevel)) {
            return
        }
        clientMsgLogger.at(logLevel) {
            this.message = formatClientMessageLine("RECV", accountId, playerId, msgId, message, bodySize)
        }
    }

    fun logClientRecvBytes(
        accountId: String?,
        playerId: Long?,
        msgId: MsgId,
        body: ByteString,
    ) {
        val logLevel = resolveClientMsgLogLevel(msgId)
        if (!clientMsgLogger.isLoggingEnabledFor(logLevel)) {
            return
        }
        val bodySize = body.size()
        val parsedMessage = if (bodySize <= MAX_DETAIL_LOG_BYTES) {
            ClientMsgProtocol.parseMessage(msgId, body)
        } else {
            null
        }
        clientMsgLogger.at(logLevel) {
            this.message = formatClientMessageLine("RECV", accountId, playerId, msgId, parsedMessage, bodySize)
        }
    }

    fun logClientRecvInvalid(
        accountId: String?,
        playerId: Long?,
        msgId: MsgId,
        bodySize: Int,
    ) {
        clientMsgLogger.warn {
            "[RECV][${formatAccountTag(accountId)}][${formatPlayerTag(playerId)}] $msgId size=$bodySize (invalid_proto)"
        }
    }

    fun logClientSend(
        accountId: String?,
        playerId: Long?,
        msgId: MsgId,
        message: Message,
        bodySize: Int = message.serializedSize,
    ) {
        if (msgId == MsgId.MsgNone) {
            return
        }
        val logLevel = resolveClientMsgLogLevel(msgId)
        if (!clientMsgLogger.isLoggingEnabledFor(logLevel)) {
            return
        }
        clientMsgLogger.at(logLevel) {
            this.message = formatClientMessageLine("SEND", accountId, playerId, msgId, message, bodySize)
        }
    }

    fun logClientSendBytes(
        accountId: String?,
        playerId: Long?,
        msgId: MsgId,
        body: ByteString,
    ) {
        if (msgId == MsgId.MsgNone) {
            return
        }
        val logLevel = resolveClientMsgLogLevel(msgId)
        if (!clientMsgLogger.isLoggingEnabledFor(logLevel)) {
            return
        }
        val bodySize = body.size()
        val parsedMessage = if (bodySize <= MAX_DETAIL_LOG_BYTES) {
            ClientMsgProtocol.parseMessage(msgId, body)
        } else {
            null
        }
        clientMsgLogger.at(logLevel) {
            this.message = formatClientMessageLine("SEND", accountId, playerId, msgId, parsedMessage, bodySize)
        }
    }

    fun isHttpInfoEnabled(): Boolean {
        return httpMsgLogger.isLoggingEnabledFor(Level.INFO)
    }

    fun logHttp(
        httpMethod: String,
        requestPath: String,
        statusCode: Int,
        costMillis: Long,
        requestParams: String,
        responseBody: String,
    ) {
        if (!httpMsgLogger.isLoggingEnabledFor(Level.INFO)) {
            return
        }
        httpMsgLogger.info {
            formatHttpLine(
                httpMethod = httpMethod,
                requestPath = requestPath,
                statusCode = statusCode,
                costMillis = costMillis,
                requestParams = requestParams,
                responseBody = responseBody,
            )
        }
    }

    fun logHttpError(
        httpMethod: String,
        requestPath: String,
        statusCode: Int,
        costMillis: Long,
        requestParams: String,
        exception: Throwable,
    ) {
        httpMsgLogger.warn {
            formatHttpErrorLine(
                httpMethod = httpMethod,
                requestPath = requestPath,
                statusCode = statusCode,
                costMillis = costMillis,
                requestParams = requestParams,
                exception = exception,
            )
        }
    }

    fun formatHttpLine(
        httpMethod: String,
        requestPath: String,
        statusCode: Int,
        costMillis: Long,
        requestParams: String,
        responseBody: String,
    ): String {
        return "[HTTP] $httpMethod $requestPath status=$statusCode cost=${costMillis}ms " +
            "req=${truncateHttpPayload(requestParams)} resp=${truncateHttpPayload(responseBody)}"
    }

    fun formatHttpErrorLine(
        httpMethod: String,
        requestPath: String,
        statusCode: Int,
        costMillis: Long,
        requestParams: String,
        exception: Throwable,
    ): String {
        val errorClassName = exception.javaClass.simpleName.ifEmpty { "Throwable" }
        val errorMessage = exception.message
        val errorDetail = if (errorMessage.isNullOrBlank()) {
            errorClassName
        } else {
            "$errorClassName: $errorMessage"
        }
        return "[HTTP-ERR] $httpMethod $requestPath status=$statusCode cost=${costMillis}ms " +
            "req=${truncateHttpPayload(requestParams)} err=$errorDetail"
    }

    fun logRpcSend(
        logLevel: Level,
        fromOrigin: String,
        toEndpoint: String,
        payload: Any?,
        costMillis: Long?,
    ) {
        if (!rpcMsgLogger.isLoggingEnabledFor(logLevel)) {
            return
        }
        rpcMsgLogger.at(logLevel) {
            this.message = formatFlowLine("RPC-SEND", fromOrigin, toEndpoint, payload, costMillis, includeBody = true)
        }
    }

    fun logRpcRecv(
        logLevel: Level,
        fromOrigin: String,
        toEndpoint: String,
        payload: Any?,
        costMillis: Long?,
    ) {
        if (!rpcMsgLogger.isLoggingEnabledFor(logLevel)) {
            return
        }
        rpcMsgLogger.at(logLevel) {
            this.message = formatFlowLine("RPC-RECV", fromOrigin, toEndpoint, payload, costMillis, includeBody = true)
        }
    }

    fun logRpcError(
        fromOrigin: String,
        toEndpoint: String,
        costMillis: Long,
        status: Status,
    ) {
        val statusDescription = status.description
        val detailSuffix = if (statusDescription.isNullOrBlank()) {
            ""
        } else {
            " desc=$statusDescription"
        }
        rpcMsgLogger.warn {
            "[RPC-ERR][${formatOriginTag(fromOrigin)} -> ${formatOriginTag(toEndpoint)}] " +
                "cost=${costMillis}ms status=${status.code}$detailSuffix"
        }
    }

    fun logActorRecv(
        fromOrigin: String,
        targetActorOrigin: String,
        ask: MessageLite,
        includeBody: Boolean,
    ) {
        val protoName = ask.javaClass.simpleName
        val logLevel = resolveActorLogLevel(protoName)
        if (!actorMsgLogger.isLoggingEnabledFor(logLevel)) {
            return
        }
        actorMsgLogger.at(logLevel) {
            this.message = formatFlowLine(
                directionTag = "ACTOR-RECV",
                fromOrigin = fromOrigin,
                toOrigin = targetActorOrigin,
                payload = ask,
                costMillis = null,
                includeBody = includeBody,
            )
        }
    }

    fun logActorSend(
        actorOrigin: String,
        callerOrigin: String,
        askName: String,
        answer: MessageLite,
        costMillis: Long,
        includeBody: Boolean,
    ) {
        val logLevel = resolveActorLogLevel(askName)
        if (!actorMsgLogger.isLoggingEnabledFor(logLevel)) {
            return
        }
        actorMsgLogger.at(logLevel) {
            this.message = formatFlowLine(
                directionTag = "ACTOR-SEND",
                fromOrigin = actorOrigin,
                toOrigin = callerOrigin,
                payload = answer,
                costMillis = costMillis,
                includeBody = includeBody,
            )
        }
    }

    fun formatClientMessageLine(
        directionTag: String,
        accountId: String?,
        playerId: Long?,
        msgId: MsgId,
        message: MessageOrBuilder?,
        bodySize: Int,
    ): String {
        val prefix = "[$directionTag][${formatAccountTag(accountId)}][${formatPlayerTag(playerId)}] $msgId size=$bodySize"
        if (message == null || bodySize > MAX_DETAIL_LOG_BYTES) {
            return prefix
        }
        return "$prefix msg=${ProtoJson.printSafe(message)}"
    }

    fun formatFlowLine(
        directionTag: String,
        fromOrigin: String,
        toOrigin: String,
        payload: Any?,
        costMillis: Long?,
        includeBody: Boolean,
    ): String {
        val lineBuilder = StringBuilder()
        lineBuilder.append('[')
            .append(directionTag)
            .append("][")
            .append(formatOriginTag(fromOrigin))
            .append(" -> ")
            .append(formatOriginTag(toOrigin))
            .append(']')

        if (payload != null) {
            val payloadName = payload.javaClass.simpleName
            if (payloadName.isNotEmpty()) {
                lineBuilder.append(' ').append(payloadName)
            }
        }
        if (costMillis != null) {
            lineBuilder.append(" cost=").append(costMillis).append("ms")
        }
        appendPayloadDetail(lineBuilder, payload, includeBody)
        return lineBuilder.toString()
    }

    private fun appendPayloadDetail(lineBuilder: StringBuilder, payload: Any?, includeBody: Boolean) {
        if (payload == null) {
            return
        }
        if (payload is MessageOrBuilder) {
            val payloadSize = if (payload is MessageLite) {
                payload.serializedSize
            } else {
                -1
            }
            if (payloadSize >= 0) {
                lineBuilder.append(" size=").append(payloadSize)
            }
            if (includeBody && payloadSize in 0..MAX_DETAIL_LOG_BYTES) {
                lineBuilder.append(" msg=").append(ProtoJson.printSafe(payload))
            }
            return
        }
        if (includeBody) {
            lineBuilder.append(" payload=").append(payload)
        }
    }

    private fun formatAccountTag(accountId: String?): String {
        if (accountId.isNullOrBlank()) {
            return EMPTY_IDENTITY
        }
        return accountId
    }

    private fun formatPlayerTag(playerId: Long?): String {
        if (playerId == null || playerId <= 0L) {
            return EMPTY_IDENTITY
        }
        return playerId.toString()
    }

    private fun formatOriginTag(origin: String?): String {
        if (origin.isNullOrBlank()) {
            return EMPTY_IDENTITY
        }
        return origin
    }

    private fun truncateHttpPayload(rawPayload: String): String {
        if (rawPayload.length <= MAX_DETAIL_LOG_BYTES) {
            return rawPayload
        }
        return "${rawPayload.substring(0, MAX_DETAIL_LOG_BYTES)}...(truncated,len=${rawPayload.length})"
    }
}
