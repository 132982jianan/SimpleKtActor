package game.common.netty

import io.netty.buffer.ByteBuf
import io.netty.channel.ChannelHandlerContext
import io.netty.handler.codec.MessageToMessageCodec
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame

/**
 * BinaryWebSocketFrame 与 ByteBuf 双向适配器，衔接 WebSocket 协议层与 SLM varint32+AES 编解码层。
 */
class WebSocketFrameCodec : MessageToMessageCodec<BinaryWebSocketFrame, ByteBuf>() {
    override fun encode(channelHandlerContext: ChannelHandlerContext, byteBuf: ByteBuf, outputList: MutableList<Any>) {
        outputList.add(BinaryWebSocketFrame(byteBuf.retain()))
    }

    override fun decode(
        channelHandlerContext: ChannelHandlerContext,
        webSocketFrame: BinaryWebSocketFrame,
        outputList: MutableList<Any>,
    ) {
        outputList.add(webSocketFrame.content().retain())
    }
}
