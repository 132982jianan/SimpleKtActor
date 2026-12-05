package game.common.proto

import com.google.protobuf.ByteString
import com.google.protobuf.Descriptors
import com.google.protobuf.DynamicMessage
import com.google.protobuf.InvalidProtocolBufferException
import com.google.protobuf.Message
import com.google.protobuf.Parser
import game.proto.ClientMsg
import game.proto.ErrorCode
import game.proto.MsgId

/** 客户端消息类型、协议号和非法请求回包的公共约定。 */
object ClientMsgProtocol {
    fun isRequest(id: MsgId): Boolean = id != MsgId.UNRECOGNIZED && id.number % 2 == 1

    private val fullName2OutboundMsgIdMap = MsgId.values()
        .filter { it.name.endsWith("Resp") || it.name.endsWith("Push") }
        .associateBy { "${MsgId.getDescriptor().file.`package`}.${it.name.removePrefix("Msg")}" }

    private val msgId2MessageParserMap: Map<MsgId, Parser<out Message>> by lazy {
        val packageName = MsgId::class.java.packageName
        MsgId.values()
            .filter { it != MsgId.MsgNone && it != MsgId.UNRECOGNIZED }
            .associateWith { id ->
                val className = "$packageName.${id.name.removePrefix("Msg")}"
                val defaultInstance = Class.forName(className).getMethod("getDefaultInstance").invoke(null) as Message
                defaultInstance.parserForType
            }
    }

    /** 按客户端协议号解析二进制消息体（用于日志输出等通用场景）。 */
    fun parseMessage(id: MsgId, body: ByteString): Message? {
        val parser = msgId2MessageParserMap[id] ?: return null
        return try {
            parser.parseFrom(body)
        } catch (_: InvalidProtocolBufferException) {
            null
        }
    }

    /** 按客户端响应或推送的 Protobuf 全名查找线上协议号。 */
    fun resolveOutboundMsgId(message: Message): MsgId =
        requireNotNull(fullName2OutboundMsgIdMap[message.descriptorForType.fullName]) {
            "未注册的客户端下行消息 ${message.descriptorForType.fullName}"
        }

    // 通用错误回包也使用协议生成的类型。首次建立索引时校验每个响应的生成类和全名。
    private val respName2DescriptorMap by lazy {
        fullName2OutboundMsgIdMap.values.filter { it.name.endsWith("Resp") }.associate { id ->
            val className = MsgId::class.java.packageName + "." + id.name.removePrefix("Msg")
            val type = Class.forName(className).getMethod("getDescriptor").invoke(null) as Descriptors.Descriptor
            check(fullName2OutboundMsgIdMap[type.fullName] == id) { "消息号 ${id.name} 与响应类型 ${type.fullName} 不一致" }
            type.name to type
        }
    }

    fun buildInvalidRequestReply(id: MsgId, remainBeans: Long? = null): ClientMsg {
        val type = respName2DescriptorMap.getValue(id.name.removePrefix("Msg").removeSuffix("Req") + "Resp")
        val response = DynamicMessage.newBuilder(type)
        type.findFieldByName("code")?.let { response.setField(it, ErrorCode.ErrInvalidParam.valueDescriptor) }
        if (remainBeans != null) {
            type.findFieldByName("remainBeans")?.let { response.setField(it, remainBeans) }
        }
        return ProtoHelper.wrap(response.build())
    }
}
