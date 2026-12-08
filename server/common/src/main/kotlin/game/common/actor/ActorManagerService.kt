package game.common.actor

import com.google.protobuf.MessageLite
import game.common.service.IService
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel

/**
 * 全局 Actor 管理器（严格参考 SLM ActorManagerService，并扩展 Protobuf 一等公民通信 callProto / postProto）：
 * 统一管理当前节点上所有 ActorGroup 的注册、投递、挂起调用、广播与优雅停机。
 */
class ActorManagerService : IService {
    private val actorIdClass2ActorGroupMap = ConcurrentHashMap<KClass<out ActorIdBase>, ActorGroup<*, *>>()

    inline fun <reified ActorId : ActorIdBase, ActorState : ActorStateBase<ActorId>> serve(
        capacity: Int = Channel.UNLIMITED,
        onBufferOverflow: BufferOverflow = BufferOverflow.SUSPEND,
        block: ActorRegistryBuilder<ActorId, ActorState>.() -> Unit,
    ): ActorGroup<ActorId, ActorState> {
        val builder = ActorRegistryBuilder<ActorId, ActorState>()
        builder.block()
        val group = ActorGroup(builder.build(), capacity, onBufferOverflow)
        registerGroup(ActorId::class, group)
        return group
    }

    fun <ActorId : ActorIdBase, ActorState : ActorStateBase<ActorId>> registerGroup(
        idType: KClass<ActorId>,
        group: ActorGroup<ActorId, ActorState>,
    ) {
        // [BUGFIX] 修复重复注册同一 ActorId 分组时静默覆盖导致旧分组协程与实例孤儿化的问题。
        val previous = actorIdClass2ActorGroupMap.putIfAbsent(idType, group)
        require(previous == null) { "ActorId 分组重复注册: ${idType.qualifiedName}" }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <ActorId : ActorIdBase> getGroup(idType: KClass<out ActorId>): ActorGroup<ActorId, ActorStateBase<ActorId>>? {
        return actorIdClass2ActorGroupMap[idType] as? ActorGroup<ActorId, ActorStateBase<ActorId>>
    }

    /**
     * 使用 Protobuf 消息异步投递到目标 Actor（fire-and-forget）。
     */
    fun <ActorId : ActorIdBase, Ask : MessageLite> postProto(
        actorId: ActorId,
        proto: Ask,
        initialState: ActorStateBase<ActorId>? = null,
    ): Unit? {
        val group = getGroup(actorId::class) ?: return null
        return group.postProto(actorId, proto, initialState)
    }

    /**
     * 使用 Protobuf 消息挂起调用目标 Actor 并直接返回 Protobuf 响应。
     */
    suspend fun <ActorId : ActorIdBase, Ask : MessageLite, Answer : MessageLite> callProto(
        actorId: ActorId,
        proto: Ask,
    ): Answer? {
        val group = getGroup(actorId::class) ?: return null
        return group.callProto(actorId, proto)
    }

    fun <ActorId : ActorIdBase, Ask : MessageLite> broadcastProto(
        idType: KClass<ActorId>,
        proto: Ask,
    ): Int {
        val group = getGroup(idType) ?: return 0
        return group.broadcastProto(proto)
    }

    inline fun <reified ActorId : ActorIdBase, Ask : MessageLite> broadcastProto(
        proto: Ask,
    ): Int {
        return broadcastProto(ActorId::class, proto)
    }

    suspend fun <ActorId : ActorIdBase, Ask : MessageLite> finalizeProto(
        idType: KClass<ActorId>,
        proto: Ask,
    ) {
        val group = getGroup(idType) ?: return
        group.closeAccepting()
        group.broadcastProto(proto)
        group.join()
    }

    // [BUGFIX] 停服时统一关闭并等待所有未主动 finalize 的 ActorGroup（如 Center 侧 Actor），避免关库/停线程池时仍有 Actor 在运行。
    override suspend fun onShutdown() {
        val groups = actorIdClass2ActorGroupMap.values.toList()
        for (group in groups) {
            group.closeAccepting()
        }
        for (group in groups) {
            group.shutdown()
        }
        actorIdClass2ActorGroupMap.clear()
    }
}
