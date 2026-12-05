package game.common.actor

import com.google.protobuf.MessageLite
import kotlin.reflect.KClass

/**
 * Actor 消息处理器注册表（不可变），按 Protobuf 消息类型查找处理器。
 */
class ActorRegistry<ActorId : ActorIdBase, ActorState : ActorStateBase<ActorId>>(
    private val protoClass2ActorTaskMap: Map<KClass<out MessageLite>, ActorTask<ActorId, ActorState, *, *>> = emptyMap(),
) {
    @Suppress("UNCHECKED_CAST")
    fun <Ask : MessageLite, Answer : MessageLite> getProtoTask(
        protoClass: KClass<out Ask>,
    ): ActorTask<ActorId, ActorState, Answer, Ask>? {
        return protoClass2ActorTaskMap[protoClass] as? ActorTask<ActorId, ActorState, Answer, Ask>
    }
}
