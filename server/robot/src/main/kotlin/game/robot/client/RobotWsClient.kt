package game.robot.client

import com.google.protobuf.MessageLite
import game.common.netty.WebSocketFrameCodec
import game.proto.ClientMsg
import game.proto.HeartBeatReq
import game.proto.MsgId
import io.netty.bootstrap.Bootstrap
import io.netty.channel.Channel
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInitializer
import io.netty.channel.EventLoopGroup
import io.netty.channel.SimpleChannelInboundHandler
import io.netty.channel.socket.SocketChannel
import io.netty.channel.socket.nio.NioSocketChannel
import io.netty.handler.codec.http.DefaultHttpHeaders
import io.netty.handler.codec.http.HttpClientCodec
import io.netty.handler.codec.http.HttpObjectAggregator
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshakerFactory
import io.netty.handler.codec.http.websocketx.WebSocketClientProtocolHandler
import io.netty.handler.codec.http.websocketx.WebSocketVersion
import io.netty.handler.codec.protobuf.ProtobufDecoder
import io.netty.handler.codec.protobuf.ProtobufEncoder
import io.netty.handler.codec.protobuf.ProtobufVarint32FrameDecoder
import io.netty.handler.codec.protobuf.ProtobufVarint32LengthFieldPrepender
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/*
 * 功能：压测机器人 WebSocket 长连接客户端，封装 Portal 选服、RSA/AES 握手、Proto 收发与 10 秒心跳保活。
 */
class RobotWsClient(
    private val eventLoopGroup: EventLoopGroup,
    private val scope: CoroutineScope,
    private val onMessage: (ClientMsg) -> Unit,
    private val onDisconnect: (Throwable?) -> Unit,
) {
    companion object {
        private val httpClient: HttpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build()
        private val json = Json { ignoreUnknownKeys = true }

        /*
         * 功能：向 Portal HTTP GET /game 拉取可用 Game 节点的 WebSocket 接入地址。
         */
        fun fetchGameWsUrl(portalBaseUrl: String): String {
            val base = portalBaseUrl.trim().trimEnd('/')
            val request = HttpRequest.newBuilder()
                .uri(URI.create("$base/game"))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build()
            val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() !in 200..299) {
                throw IllegalStateException("请求 Portal 失败: HTTP ${response.statusCode()}")
            }
            val reply = json.decodeFromString<PortalAddressReply>(response.body())
            if (reply.ip.isBlank() || reply.port <= 0) {
                throw IllegalStateException("Portal 未返回可用 Game 节点: ${response.body()}")
            }
            val host = if (reply.ip.contains(':') && !reply.ip.startsWith('[')) {
                "[${reply.ip}]"
            } else {
                reply.ip
            }
            return "ws://$host:${reply.port}/ws"
        }
    }

    @Volatile
    private var channel: Channel? = null
    private var heartbeatJob: Job? = null

    /*
     * 功能：连接指定 WebSocket 地址并挂起等待 RSA/AES 密钥交换完成。
     */
    suspend fun connect(wsUrl: String, timeoutMs: Long = 10_000L) {
        val uri = URI.create(wsUrl)
        val port = if (uri.port > 0) {
            uri.port
        } else if (uri.scheme.equals("wss", ignoreCase = true)) {
            443
        } else {
            80
        }
        val handshakeFuture = CompletableDeferred<Unit>()
        val handshaker = WebSocketClientHandshakerFactory.newHandshaker(
            uri,
            WebSocketVersion.V13,
            null,
            true,
            DefaultHttpHeaders(),
            2 * 1024 * 1024,
        )

        val bootstrap = Bootstrap()
            .group(eventLoopGroup)
            .channel(NioSocketChannel::class.java)
            .handler(object : ChannelInitializer<SocketChannel>() {
                override fun initChannel(ch: SocketChannel) {
                    val p = ch.pipeline()
                    p.addLast(HttpClientCodec())
                    p.addLast(HttpObjectAggregator(65536))
                    p.addLast(WebSocketClientProtocolHandler(handshaker))
                    p.addLast(WebSocketFrameCodec())
                    p.addLast(ProtobufVarint32FrameDecoder())
                    p.addLast(ProtobufVarint32LengthFieldPrepender())
                    p.addLast(CryptClientCodec(handshakeFuture))
                    p.addLast(ProtobufDecoder(ClientMsg.getDefaultInstance()))
                    p.addLast(ProtobufEncoder())
                    p.addLast(object : SimpleChannelInboundHandler<ClientMsg>() {
                        override fun channelRead0(ctx: ChannelHandlerContext, msg: ClientMsg) {
                            onMessage(msg)
                        }

                        override fun channelInactive(ctx: ChannelHandlerContext) {
                            onDisconnect(null)
                            super.channelInactive(ctx)
                        }

                        override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
                            if (!handshakeFuture.isCompleted) {
                                handshakeFuture.completeExceptionally(cause)
                            }
                            onDisconnect(cause)
                            ctx.close()
                        }
                    })
                }
            })

        val connectFuture = bootstrap.connect(uri.host, port)
        val connectedDeferred = CompletableDeferred<Channel>()
        connectFuture.addListener { f ->
            if (f.isSuccess) {
                connectedDeferred.complete(connectFuture.channel())
            } else {
                connectedDeferred.completeExceptionally(f.cause() ?: IllegalStateException("连接失败: $wsUrl"))
            }
        }

        val ch = withTimeout(timeoutMs) {
            connectedDeferred.await()
        }
        channel = ch

        withTimeout(timeoutMs) {
            handshakeFuture.await()
        }
        startHeartbeat()
    }

    /*
     * 功能：封装并异步发送加密后的 ClientMsg 业务请求。
     */
    fun sendProto(msgId: MsgId, body: MessageLite) {
        val ch = channel
        if (ch == null || !ch.isActive) {
            return
        }
        val packet = ClientMsg.newBuilder()
            .setMsgId(msgId)
            .setBody(body.toByteString())
            .build()
        ch.writeAndFlush(packet)
    }

    /*
     * 功能：返回当前底层 WebSocket 连接是否处于活跃状态。
     */
    fun isConnected(): Boolean {
        val ch = channel
        return ch != null && ch.isActive
    }

    /*
     * 功能：停止心跳并关闭底层 Netty 通道。
     */
    fun close() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        val ch = channel
        channel = null
        if (ch != null && ch.isOpen) {
            ch.close()
        }
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && isConnected()) {
                delay(10_000L)
                if (!isConnected()) {
                    break
                }
                sendProto(
                    MsgId.MsgHeartBeatReq,
                    HeartBeatReq.newBuilder().setClientTime(System.currentTimeMillis()).build(),
                )
            }
        }
    }
}
