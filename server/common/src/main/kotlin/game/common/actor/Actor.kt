package game.common.actor

import game.common.coroutine.Dispatcher
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val logger = KotlinLogging.logger {}

/**
 * 组合式 Actor 容器（严格参考 SLM Actor 实现）：
 * 同一 ActorId 绑定独立单并发协程与 Channel 邮箱，保证状态访问完全串行无锁。
 */
class Actor<ActorId : ActorIdBase, ActorState : ActorStateBase<ActorId>>(
    val actorId: ActorId,
    private val actorGroup: ActorGroup<ActorId, ActorState>,
    capacity: Int = Channel.UNLIMITED,
    onBufferOverflow: BufferOverflow = BufferOverflow.SUSPEND,
) {
    lateinit var state: ActorState

    private val mailboxChannel = Channel<ActorInvokeBase<ActorId, ActorState>>(capacity, onBufferOverflow)

    // [BUGFIX] 修复原 lateinit var actorLoopJob 非 volatile 且在 putIfAbsent 与 start() 之间存在未初始化窗口，
    // 导致并发调用 join()（如停服 finalizeProto）直接跳过等待的竞态 Bug；改用构造即就绪的 CompletableDeferred 表达退出完成。
    private val completed = CompletableDeferred<Unit>()

    @Volatile
    private var closed: Boolean = false

    private val closeHooks = mutableListOf<suspend () -> Unit>()

    fun hasState(): Boolean {
        return ::state.isInitialized
    }

    fun isClosed(): Boolean {
        return closed
    }

    fun onClose(hook: suspend () -> Unit) {
        closeHooks.add(hook)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun start(firstInvoke: ActorInvokeBase<ActorId, ActorState>) {
        val serialDispatcher = Dispatcher.Actor.limitedParallelism(1)
        val actorOrigin = CallOrigin.formatActor(actorId)
        val job = actorGroup.scope.launch(
            serialDispatcher + CoroutineName("actor-$actorId") + CallOriginContext(actorOrigin),
        ) {
            mainLoop(firstInvoke)
        }
        // [BUGFIX] 兜底处理协程在尚未进入 mainLoop 前即被取消的极端情况，确保 completed 必定完成，避免 join() 永久挂起。
        job.invokeOnCompletion {
            if (!completed.isCompleted) {
                closed = true
                mailboxChannel.close()
                drainRemaining()
                actorGroup.remove(actorId, this)
                completed.complete(Unit)
            }
        }
    }

    private suspend fun mainLoop(firstInvoke: ActorInvokeBase<ActorId, ActorState>) {
        try {
            firstInvoke.callProcess(this, true)
            while (!closed) {
                val invoke = try {
                    mailboxChannel.receive()
                } catch (_: ClosedReceiveChannelException) {
                    break
                }
                if (closed) {
                    invoke.returnException(ActorNotFoundException(actorId))
                    break
                }
                invoke.callProcess(this, false)
            }
        } catch (cancellationException: CancellationException) {
            // [BUGFIX] 显式透传协程取消异常，避免主循环将正常取消误记为错误日志并破坏结构化取消。
            throw cancellationException
        } catch (exception: Throwable) {
            logger.error(exception) { "Actor[$actorId] 主循环异常退出" }
        } finally {
            closed = true
            mailboxChannel.close()
            drainRemaining()
            // [BUGFIX] 关闭钩子可能包含挂起操作（落库/RPC），需放在 NonCancellable 中执行，避免协程被取消时钩子直接失败；
            // 且在钩子全部执行完成后再从 ActorGroup 移除并完成 completed，确保同 ActorId 不会出现新旧实例并发重叠。
            withContext(NonCancellable) {
                for (hook in closeHooks) {
                    try {
                        hook()
                    } catch (exception: Throwable) {
                        logger.error(exception) { "Actor[$actorId] 执行关闭钩子异常" }
                    }
                }
            }
            actorGroup.remove(actorId, this)
            completed.complete(Unit)
        }
    }

    private fun drainRemaining() {
        while (true) {
            val pendingInvoke = mailboxChannel.tryReceive().getOrNull() ?: break
            pendingInvoke.returnException(ActorNotFoundException(actorId))
        }
    }

    internal fun send(invoke: ActorInvokeBase<ActorId, ActorState>): Boolean {
        if (closed) {
            return false
        }
        return mailboxChannel.trySend(invoke).isSuccess
    }

    fun close() {
        if (!closed) {
            closed = true
            mailboxChannel.close()
        }
    }

    suspend fun join() {
        completed.await()
    }

}
