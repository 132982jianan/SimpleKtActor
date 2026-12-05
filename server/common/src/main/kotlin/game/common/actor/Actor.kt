package game.common.actor

import game.common.coroutine.Dispatcher
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.launch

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
    private lateinit var actorLoopJob: Job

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
        actorLoopJob = actorGroup.scope.launch(
            serialDispatcher + CoroutineName("actor-$actorId") + CallOriginContext(actorOrigin),
        ) {
            mainLoop(firstInvoke)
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
        } catch (ex: Throwable) {
            logger.error(ex) { "Actor[$actorId] 主循环异常退出" }
        } finally {
            closed = true
            mailboxChannel.close()
            drainRemaining()
            actorGroup.remove(actorId, this)
            for (hook in closeHooks) {
                try {
                    hook()
                } catch (ex: Throwable) {
                    logger.error(ex) { "Actor[$actorId] 执行关闭钩子异常" }
                }
            }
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
        if (::actorLoopJob.isInitialized) {
            actorLoopJob.join()
        }
    }

}
