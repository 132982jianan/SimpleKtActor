package game.common.actor

import com.google.protobuf.MessageLite
import game.common.log.CallOrigin
import game.common.log.MsgLog
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CompletableDeferred

private val logger = KotlinLogging.logger {}

/**
 * 具体的 Actor 消息执行单元，支持 fire-and-forget（post）与挂起等待结果（call）。
 */
class ActorInvoke<
    ActorId : ActorIdBase,
    ActorState : ActorStateBase<ActorId>,
    Answer : MessageLite,
    Ask : MessageLite,
>(
    val req: Ask,
    val task: ActorTask<ActorId, ActorState, Answer, Ask>,
    val callerOrigin: String = "-",
    val rpcServicePrefix: String? = null,
) : ActorInvokeBase<ActorId, ActorState> {

    private var answerDeferred: CompletableDeferred<Answer>? = null

    fun callPrepare() {
        answerDeferred = CompletableDeferred()
    }

    suspend fun callAwait(): Answer {
        val pendingDeferred = answerDeferred ?: throw IllegalStateException("callPrepare() must be called before callAwait()")
        return pendingDeferred.await()
    }

    override suspend fun callProcess(actor: Actor<ActorId, ActorState>, spawning: Boolean) {
        val targetActorOrigin = CallOrigin.formatActor(actor.actorId)
        val askName = req.javaClass.simpleName
        val includeBody = rpcServicePrefix == null || !askName.startsWith(rpcServicePrefix)
        val startNanos = System.nanoTime()
        MsgLog.logActorRecv(
            fromOrigin = callerOrigin,
            targetActorOrigin = targetActorOrigin,
            ask = req,
            includeBody = includeBody,
        )
        try {
            val answer = task.func(actor, req, spawning)
            val awaitingAnswer = answerDeferred != null
            if (awaitingAnswer) {
                val costMillis = (System.nanoTime() - startNanos) / 1_000_000L
                val includeAnswerBody = rpcServicePrefix == null || !answer.javaClass.simpleName.startsWith(rpcServicePrefix)
                MsgLog.logActorSend(
                    actorOrigin = targetActorOrigin,
                    callerOrigin = callerOrigin,
                    askName = askName,
                    answer = answer,
                    costMillis = costMillis,
                    includeBody = includeAnswerBody,
                )
            }
            answerDeferred?.complete(answer)
        } catch (ex: Throwable) {
            logger.error(ex) { "Actor[$targetActorOrigin] 处理消息 $askName 异常 (from=$callerOrigin)" }
            if (answerDeferred != null) {
                answerDeferred?.completeExceptionally(ex)
            }
        }
    }

    override fun returnException(cause: Throwable) {
        answerDeferred?.completeExceptionally(cause)
    }

    override fun canSpawn(): Boolean {
        return task.spawn
    }

    override fun canRequest(): Boolean {
        return task.request
    }
}
