package game.common.actor

import com.google.protobuf.MessageLite
import game.common.coroutine.Dispatcher
import game.common.log.CallOrigin
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.ConcurrentHashMap

private val logger = KotlinLogging.logger {}

/**
 * 同类 ActorId 的运行时实例组，使用 ConcurrentHashMap + putIfAbsent 保证 Actor 原子创建。
 */
class ActorGroup<ActorId : ActorIdBase, ActorState : ActorStateBase<ActorId>>(
    private val registry: ActorRegistry<ActorId, ActorState>,
    private val capacity: Int = Channel.UNLIMITED,
    private val onBufferOverflow: BufferOverflow = BufferOverflow.SUSPEND,
) {
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)

    private val actorId2ActorMap = ConcurrentHashMap<ActorId, Actor<ActorId, ActorState>>()

    @Volatile
    private var acceptingSpawn: Boolean = true

    // 仅创建 Actor 的消息可附带本进程初始状态，例如 Game 的 Netty Channel。
    fun <Ask : MessageLite> postProto(
        actorId: ActorId,
        proto: Ask,
        initialState: ActorState? = null,
    ): Unit? {
        val task = registry.getProtoTask<Ask, MessageLite>(proto::class)
        if (task == null) {
            logger.warn { "未找到 Protobuf 消息处理器: actorId=$actorId, proto=${proto::class.simpleName}" }
            return null
        }
        require(initialState == null || (task.spawn && !task.request)) { "初始状态只能随创建 Actor 的消息传入" }
        val invoke = ActorInvoke(
            req = proto,
            task = task,
            callerOrigin = CallOrigin.currentOrInfer(),
            rpcServicePrefix = CallOrigin.currentRpcServicePrefix(),
        )
        if (!dispatch(actorId, invoke, initialState)) {
            return null
        }
        return Unit
    }

    suspend fun <Ask : MessageLite, Answer : MessageLite> callProto(actorId: ActorId, proto: Ask): Answer? {
        val task = registry.getProtoTask<Ask, Answer>(proto::class)
        if (task == null) {
            logger.warn { "未找到 Protobuf 消息处理器: actorId=$actorId, proto=${proto::class.simpleName}" }
            return null
        }
        val invoke = ActorInvoke(
            req = proto,
            task = task,
            callerOrigin = CallOrigin.currentOrInfer(),
            rpcServicePrefix = CallOrigin.currentRpcServicePrefix(),
        )
        invoke.callPrepare()
        if (!dispatch(actorId, invoke)) {
            return null
        }
        return try {
            invoke.callAwait()
        } catch (_: ActorNotFoundException) {
            null
        }
    }

    private fun dispatch(
        actorId: ActorId,
        invoke: ActorInvokeBase<ActorId, ActorState>,
        initialState: ActorState? = null,
    ): Boolean {
        val existingActor = actorId2ActorMap[actorId]
        if (existingActor != null) {
            if (!invoke.canRequest()) {
                return false
            }
            if (existingActor.send(invoke)) {
                return true
            }
        }

        if (!invoke.canSpawn() || !acceptingSpawn) {
            return false
        }

        val candidateActor = Actor(actorId, this, capacity, onBufferOverflow)
        if (initialState != null) {
            candidateActor.state = initialState
        }
        val racedActor = actorId2ActorMap.putIfAbsent(actorId, candidateActor)
        if (racedActor == null) {
            candidateActor.start(invoke)
            return true
        }

        if (!invoke.canRequest()) {
            return false
        }
        return racedActor.send(invoke)
    }

    fun <Ask : MessageLite> broadcastProto(proto: Ask): Int {
        val task = registry.getProtoTask<Ask, MessageLite>(proto::class) ?: return 0
        val callerOrigin = CallOrigin.currentOrInfer()
        val rpcServicePrefix = CallOrigin.currentRpcServicePrefix()
        var count = 0
        for (actor in actorId2ActorMap.values) {
            if (actor.send(ActorInvoke(proto, task, callerOrigin, rpcServicePrefix))) {
                count++
            }
        }
        return count
    }

    internal fun remove(actorId: ActorId, actor: Actor<ActorId, ActorState>) {
        actorId2ActorMap.remove(actorId, actor)
    }

    fun closeAccepting() {
        acceptingSpawn = false
    }

    suspend fun join() {
        val actorSnapshot = actorId2ActorMap.values.toList()
        for (actor in actorSnapshot) {
            actor.join()
        }
    }
}
