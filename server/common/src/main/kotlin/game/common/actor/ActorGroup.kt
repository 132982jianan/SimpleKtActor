package game.common.actor

import com.google.protobuf.MessageLite
import game.common.coroutine.Dispatcher
import game.common.log.CallOrigin
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
    init {
        // [BUGFIX] 校验有界邮箱溢出策略：非挂起 postProto 底层使用 trySend，无法挂起等待，
        // 若配置有界容量 + BufferOverflow.SUSPEND 会退化为静默丢消息，启动期直接拒绝该无效组合。
        require(capacity == Channel.UNLIMITED || onBufferOverflow != BufferOverflow.SUSPEND) {
            "有界 Actor 邮箱不支持 BufferOverflow.SUSPEND，请使用 Channel.UNLIMITED 或显式丢弃策略"
        }
    }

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
        if (!dispatchAsync(actorId, invoke, initialState)) {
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
        if (!dispatchSuspend(actorId, invoke)) {
            return null
        }
        return try {
            invoke.callAwait()
        } catch (_: ActorNotFoundException) {
            null
        }
    }

    // [BUGFIX] 修复旧 Actor 正在关闭（closed=true 但尚未从 Map 移除）窗口期内，
    // 新到的 protoSpawn / protoRequestSpawn 被误判失败的并发竞态 Bug：挂起调用等待旧实例退出后重试创建。
    private suspend fun dispatchSuspend(
        actorId: ActorId,
        invoke: ActorInvokeBase<ActorId, ActorState>,
        initialState: ActorState? = null,
    ): Boolean {
        while (true) {
            val existingActor = actorId2ActorMap[actorId]
            if (existingActor != null) {
                if (!existingActor.isClosed()) {
                    if (!invoke.canRequest()) {
                        return false
                    }
                    if (existingActor.send(invoke)) {
                        return true
                    }
                    if (!existingActor.isClosed()) {
                        return false
                    }
                }
                if (!invoke.canSpawn() || !acceptingSpawn) {
                    return false
                }
                existingActor.join()
                continue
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
        }
    }

    // [BUGFIX] 同步非挂起投递同样修复关闭窗口竞态：若遇到正在关闭的旧 Actor 且本消息允许 spawn，
    // 则交由组协程等待旧实例退出后再重试创建，避免出现重连/重建偶发丢消息。
    private fun dispatchAsync(
        actorId: ActorId,
        invoke: ActorInvokeBase<ActorId, ActorState>,
        initialState: ActorState? = null,
    ): Boolean {
        while (true) {
            val existingActor = actorId2ActorMap[actorId]
            if (existingActor != null) {
                if (!existingActor.isClosed()) {
                    if (!invoke.canRequest()) {
                        return false
                    }
                    if (existingActor.send(invoke)) {
                        return true
                    }
                    if (!existingActor.isClosed()) {
                        return false
                    }
                }
                if (!invoke.canSpawn() || !acceptingSpawn) {
                    return false
                }
                scope.launch {
                    existingActor.join()
                    dispatchSuspend(actorId, invoke, initialState)
                }
                return true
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
        }
    }

    fun <Ask : MessageLite> broadcastProto(proto: Ask): Int {
        val task = registry.getProtoTask<Ask, MessageLite>(proto::class) ?: return 0
        // [BUGFIX] 广播仅应投递允许已存在 Actor 处理的 request 任务，避免误广播纯 spawn 处理器。
        if (!task.request) {
            logger.warn { "忽略向已存在 Actor 广播纯 spawn 消息: proto=${proto::class.simpleName}" }
            return 0
        }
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

    // [BUGFIX] 提供 ActorGroup 停机释放方法：先停止新建并关闭剩余 Actor 等待优雅退出，超时后再取消组协程作用域，防止协程泄漏与消息截断。
    suspend fun shutdown(gracefulTimeoutMillis: Long = 5_000L) {
        acceptingSpawn = false
        for (actor in actorId2ActorMap.values) {
            actor.close()
        }
        withTimeoutOrNull(gracefulTimeoutMillis) {
            join()
        }
        scope.cancel()
        join()
    }
}
