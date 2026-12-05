package game.game.clientMessage.registry

import game.common.proto.ClientMsgProtocol
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.proto.MsgId
import kotlin.reflect.KType
import kotlin.reflect.typeOf

/** 同一个客户端协议在整个 Game 只允许一个入口，登录阶段由 Handler 的 Owner 泛型确定。 */
class PlayerRequestRegistry : IService {
    private var msgId2PlayerRequestHandlerMap = emptyMap<MsgId, AbsPlayerRequestHandler<*, *>>()

    override fun onInit() {
        val registeredMsgId2HandlerMap = mutableMapOf<MsgId, AbsPlayerRequestHandler<*, *>>()
        for (handler in SingletonFactory.getInstances(AbsPlayerRequestHandler::class.java)) {
            val previousHandler = registeredMsgId2HandlerMap.put(handler.msgId, handler)
            require(previousHandler == null) {
                "重复的玩家协议 ${handler.msgId}，${previousHandler?.javaClass?.name} 与 ${handler.javaClass.name}"
            }
        }
        val missingRequestMsgIds = MsgId.values().filter(ClientMsgProtocol::isRequest) - registeredMsgId2HandlerMap.keys
        require(missingRequestMsgIds.isEmpty()) { "以下客户端请求缺少 Game Handler：$missingRequestMsgIds" }
        msgId2PlayerRequestHandlerMap = registeredMsgId2HandlerMap
    }

    inline fun <reified Owner : Any> find(id: MsgId): AbsPlayerRequestHandler<Owner, *>? = find(id, typeOf<Owner>())

    @PublishedApi
    @Suppress("UNCHECKED_CAST")
    internal fun <Owner : Any> find(id: MsgId, ownerType: KType): AbsPlayerRequestHandler<Owner, *>? =
        msgId2PlayerRequestHandlerMap[id]?.takeIf { it.ownerType == ownerType } as? AbsPlayerRequestHandler<Owner, *>
}
