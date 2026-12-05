package game.common.proto

import com.google.protobuf.ByteString
import com.google.protobuf.Message
import game.proto.ClientMsg
import game.proto.MsgId

/*
 功能：ClientMsg 协议打包与编解码辅助工具。
 */
object ProtoHelper {
    /*
     功能：将业务 Protobuf 消息封装为 ClientMsg。
     */
    fun wrap(message: Message): ClientMsg {
        return wrapBytes(ClientMsgProtocol.resolveOutboundMsgId(message), message.toByteString())
    }

    /*
     功能：将 ByteString 二进制体封装为 ClientMsg。
     */
    fun wrapBytes(msgId: MsgId, body: ByteString): ClientMsg {
        return ClientMsg.newBuilder()
            .setMsgId(msgId)
            .setBody(body)
            .build()
    }
}
