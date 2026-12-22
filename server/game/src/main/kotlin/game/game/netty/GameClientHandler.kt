package game.game.netty

import game.common.log.CallOrigin
import game.common.proto.ClientMsgProtocol
import game.game.modules.session.SessionService
import game.proto.ClientMsg
import game.rpc.proto.SessionClientMsgAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.SimpleChannelInboundHandler
import io.netty.handler.timeout.ReadTimeoutException
import io.netty.handler.timeout.WriteTimeoutException

/*
 功能：Netty 客户端业务处理器，将连接与上行消息经 SingletonFactory 委托给 SessionService。
 */
class GameClientHandler(
    // 当前连接在本 Game 节点的会话编号。
    private val sessionId: Long,
    private val sessionService: SessionService,
) : SimpleChannelInboundHandler<ClientMsg>() {
    companion object {
        // 模块日志
        private val logger = KotlinLogging.logger {}
    }

    /*
    连接 Game
     */
    override fun channelActive(channelHandlerContext: ChannelHandlerContext) {
        CallOrigin.withComponentOrigin("GameClientHandler.channelActive") {
            sessionService.postSessionActorConnected(sessionId, channelHandlerContext.channel())
        }
    }

    /*
    断开连接
     */
    override fun channelInactive(channelHandlerContext: ChannelHandlerContext) {
        CallOrigin.withComponentOrigin("GameClientHandler.channelInactive") {
            sessionService.postSessionActorDisconnected(sessionId)
        }
    }

    /*
    收到客户端业务请求
     */
    override fun channelRead0(channelHandlerContext: ChannelHandlerContext, clientMsg: ClientMsg) {
        if (!ClientMsgProtocol.isRequest(clientMsg.msgId)) {
            logger.warn { "忽略非请求或未知客户端消息：session=$sessionId, msgId=${clientMsg.msgIdValue}" }
            return
        }
        sessionService.postSessionActorClientMsg(
            sessionId,
            SessionClientMsgAsk.newBuilder()
                .setMsgId(clientMsg.msgId)
                .setBody(clientMsg.body)
                .build(),
        )
    }

    override fun exceptionCaught(channelHandlerContext: ChannelHandlerContext, cause: Throwable) {
        if (cause is ReadTimeoutException || cause is WriteTimeoutException) {
            logger.info { "客户端连接超时断开: session=$sessionId, cause=${cause::class.simpleName}" }
        } else {
            logger.warn(cause) { "客户端连接异常: session=$sessionId" }
        }
        channelHandlerContext.close()
    }
}
