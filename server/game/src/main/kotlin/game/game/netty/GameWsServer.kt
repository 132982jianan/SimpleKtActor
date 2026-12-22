package game.game.netty

import game.common.modules.id.model.IdGroup
import game.common.nacos.NodeId
import game.common.netty.CryptServerCodec
import game.common.netty.WebSocketFrameCodec
import game.game.modules.session.SessionService
import game.proto.ClientMsg
import io.github.oshai.kotlinlogging.KotlinLogging
import io.netty.bootstrap.ServerBootstrap
import io.netty.buffer.PooledByteBufAllocator
import io.netty.channel.Channel
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelOption
import io.netty.channel.EventLoopGroup
import io.netty.channel.WriteBufferWaterMark
import io.netty.channel.epoll.Epoll
import io.netty.channel.epoll.EpollEventLoopGroup
import io.netty.channel.epoll.EpollServerSocketChannel
import io.netty.channel.nio.NioEventLoopGroup
import io.netty.channel.socket.SocketChannel
import io.netty.channel.socket.nio.NioServerSocketChannel
import io.netty.handler.codec.http.HttpObjectAggregator
import io.netty.handler.codec.http.HttpServerCodec
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler
import io.netty.handler.codec.protobuf.ProtobufDecoder
import io.netty.handler.codec.protobuf.ProtobufEncoder
import io.netty.handler.codec.protobuf.ProtobufVarint32FrameDecoder
import io.netty.handler.codec.protobuf.ProtobufVarint32LengthFieldPrepender
import io.netty.handler.timeout.ReadTimeoutHandler
import io.netty.handler.timeout.WriteTimeoutHandler

private val logger = KotlinLogging.logger {}

/**
 * Game Netty WebSocket 服务器（严格对齐 AGENTS.md 与 SLM Pipeline 结构）。
 */
class GameWsServer(
    private val gameNodeId: NodeId,
    private val port: Int,
    private val sessionService: SessionService,
) {
    private val sessionIdGroup = IdGroup(gameNodeId.id)
    private var bossEventLoopGroup: EventLoopGroup? = null
    private var workerEventLoopGroup: EventLoopGroup? = null
    private var serverChannel: Channel? = null

    fun start() {
        // 优先使用 epoll，创建处理新连接和网络读写的事件循环。
        val useEpoll = Epoll.isAvailable()
        val createdBossGroup: EventLoopGroup = if (useEpoll) {
            EpollEventLoopGroup(1)
        } else {
            NioEventLoopGroup(1)
        }
        val createdWorkerGroup: EventLoopGroup = if (useEpoll) {
            EpollEventLoopGroup()
        } else {
            NioEventLoopGroup()
        }
        bossEventLoopGroup = createdBossGroup
        workerEventLoopGroup = createdWorkerGroup

        // 配置套接字参数和 WebSocket 协议处理链。
        val serverBootstrap = ServerBootstrap()
            .group(createdBossGroup, createdWorkerGroup)
            .channel(if (useEpoll) EpollServerSocketChannel::class.java else NioServerSocketChannel::class.java)
            .option(ChannelOption.SO_BACKLOG, 10240)
            .option(ChannelOption.ALLOCATOR, PooledByteBufAllocator.DEFAULT)
            .childOption(ChannelOption.TCP_NODELAY, true)
            .childOption(ChannelOption.SO_KEEPALIVE, true)
            .childOption(ChannelOption.ALLOCATOR, PooledByteBufAllocator.DEFAULT)
            .childOption(ChannelOption.WRITE_BUFFER_WATER_MARK, WriteBufferWaterMark(128 * 1024, 256 * 1024))
            .childHandler(object : ChannelInitializer<SocketChannel>() {
                override fun initChannel(socketChannel: SocketChannel) {
                    val sessionId = sessionIdGroup.genId()
                    socketChannel.pipeline()
                        .addLast("httpCodec", HttpServerCodec())
                        .addLast("httpAggregator", HttpObjectAggregator(65536))
                        .addLast("wsProtocol", WebSocketServerProtocolHandler("/ws", null, true, 65536))
                        // [BUGFIX] 补充 WebSocketFrameAggregator 合并分片帧（BinaryWebSocketFrame + ContinuationWebSocketFrame），
                        // 修复客户端/代理发送分片 WebSocket 二进制消息时被 WebSocketFrameCodec 丢弃导致 varint32/AES 流损坏的 Bug。
                        .addLast("wsFrameAggregator", WebSocketFrameAggregator(65536))
                        .addLast("wsFrameAdapter", WebSocketFrameCodec())
                        .addLast("readTimeout", ReadTimeoutHandler(30))
                        .addLast("writeTimeout", WriteTimeoutHandler(20))
                        .addLast("varintDecoder", ProtobufVarint32FrameDecoder())
                        .addLast("varintPrepender", ProtobufVarint32LengthFieldPrepender())
                        .addLast("cryptCodec", CryptServerCodec())
                        .addLast("protoDecoder", ProtobufDecoder(ClientMsg.getDefaultInstance()))
                        .addLast("protoEncoder", ProtobufEncoder())
                        .addLast("clientHandler", GameClientHandler(sessionId, sessionService))
                }
            })

        // 绑定端口，保留监听通道供停机时关闭。
        serverChannel = serverBootstrap.bind(port).sync().channel()

        logger.info { "Game Netty WebSocket 服务器启动完成: port=$port, path=/ws, epoll=$useEpoll" }
    }

    fun stopAccepting() {
        // 先关闭监听端口，停止接受新连接。
        try {
            serverChannel?.close()?.sync()
        } catch (exception: Exception) {
            logger.warn(exception) { "关闭 Game 监听端口异常" }
        }

        serverChannel = null
    }

    fun stop() {
        // [BUGFIX] 等待 Netty EventLoopGroup 优雅终止完成，避免停服后续关闭 DB/Redis/Dispatcher 时仍有 IO 线程活跃触发回调。
        try {
            bossEventLoopGroup?.shutdownGracefully()?.syncUninterruptibly()
        } catch (exception: Exception) {
            logger.warn(exception) { "关闭 Game Boss EventLoopGroup 异常" }
        } finally {
            bossEventLoopGroup = null
        }
        try {
            workerEventLoopGroup?.shutdownGracefully()?.syncUninterruptibly()
        } catch (exception: Exception) {
            logger.warn(exception) { "关闭 Game Worker EventLoopGroup 异常" }
        } finally {
            workerEventLoopGroup = null
        }

        logger.info { "Game Netty WebSocket 服务器已停止" }
    }
}
