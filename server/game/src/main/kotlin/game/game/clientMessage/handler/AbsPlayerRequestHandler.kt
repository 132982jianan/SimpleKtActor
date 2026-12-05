package game.game.clientMessage.handler

import com.google.protobuf.ByteString
import com.google.protobuf.InvalidProtocolBufferException
import com.google.protobuf.Message
import game.common.log.MsgLog
import game.common.service.IService
import game.proto.MsgId
import kotlin.reflect.full.allSupertypes
import kotlin.reflect.jvm.jvmErasure

/** Game 客户端请求入口。Owner 决定在哪个邮箱执行，Request 同时确定解析器和协议号。 */
abstract class AbsPlayerRequestHandler<Owner : Any, Request : Message> : IService {
    private val handlerType = javaClass.kotlin.allSupertypes.single { it.classifier == AbsPlayerRequestHandler::class }
    val ownerType = requireNotNull(handlerType.arguments[0].type)
    private val requestClass = requireNotNull(handlerType.arguments[1].type).jvmErasure.java

    @Suppress("UNCHECKED_CAST")
    private val defaultRequest = requestClass.getMethod("getDefaultInstance").invoke(null) as Request
    private val requestParser = defaultRequest.parserForType
    val msgId = MsgId.valueOf("Msg" + defaultRequest.descriptorForType.name)

    @Suppress("UNCHECKED_CAST")
    suspend fun dispatchPlayerRequest(
        owner: Owner,
        body: ByteString,
        accountId: String? = null,
        playerId: Long? = null,
    ): Boolean {
        val request = try {
            requestParser.parseFrom(body) as Request
        } catch (_: InvalidProtocolBufferException) {
            MsgLog.logClientRecvInvalid(accountId, playerId, msgId, body.size())
            return false
        }
        MsgLog.logClientRecv(accountId, playerId, msgId, request, body.size())
        handlePlayerRequest(owner, request)
        return true
    }

    abstract suspend fun handlePlayerRequest(owner: Owner, request: Request)
}
