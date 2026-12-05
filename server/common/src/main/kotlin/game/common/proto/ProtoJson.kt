package game.common.proto

import com.google.protobuf.Message
import com.google.protobuf.MessageOrBuilder
import com.google.protobuf.util.JsonFormat
import java.io.Reader

/*
 功能：Protobuf 与紧凑 JSON 互转工具（参考 SLM ProtoJson），用于收发消息与 RPC 日志打印。
 */
object ProtoJson {
    private val jsonPrinter: JsonFormat.Printer = JsonFormat.printer()
        .alwaysPrintFieldsWithNoPresence()
        .omittingInsignificantWhitespace()
        .preservingProtoFieldNames()

    private val jsonParser: JsonFormat.Parser = JsonFormat.parser().ignoringUnknownFields()

    fun merge(messageBuilder: Message.Builder, json: String) {
        jsonParser.merge(json, messageBuilder)
    }

    fun merge(messageBuilder: Message.Builder, jsonReader: Reader) {
        jsonParser.merge(jsonReader, messageBuilder)
    }

    fun print(message: MessageOrBuilder): String {
        return jsonPrinter.print(message)
    }

    fun printSafe(message: MessageOrBuilder): String {
        return try {
            jsonPrinter.print(message)
        } catch (_: Exception) {
            message.toString()
        }
    }
}
