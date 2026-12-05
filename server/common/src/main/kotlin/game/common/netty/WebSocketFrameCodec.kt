package game.common.netty

import io.netty.buffer.ByteBuf
import io.netty.channel.ChannelHandlerContext
import io.netty.handler.codec.MessageToMessageCodec
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame

/**
 * BinaryWebSocketFrame 与 ByteBuf 双向适配器，衔接 WebSocket 协议层与 SLM varint32+AES 编解码层。
 */
class WebSocketFrameCodec : MessageToMessageCodec<BinaryWebSocketFrame, ByteBuf>() {
    override fun encode(ctx: ChannelHandlerContext, msg: ByteBuf, out: MutableList<Any>) {
        out.add(BinaryWebSocketFrame(msg.retain()))
    }

    override fun decode(ctx: ChannelHandlerContext, msg: BinaryWebSocketFrame, out: MutableList<Any>) {
        out.add(msg.content().retain())
    }
}
