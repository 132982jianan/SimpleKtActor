package game.common.actor

/**
 * Actor 邮箱消息执行单元基类接口。
 */
interface ActorInvokeBase<ActorId : ActorIdBase, ActorState : ActorStateBase<ActorId>> {
    suspend fun callProcess(actor: Actor<ActorId, ActorState>, spawning: Boolean)
    fun returnException(cause: Throwable)
    fun canSpawn(): Boolean
    fun canRequest(): Boolean
}
