package game.common.actor

/**
 * 当目标 Actor 不存在或已关闭时抛出的异常（防止 call() 调用方永久挂起）。
 */
class ActorNotFoundException(val actorId: ActorIdBase) : RuntimeException("Actor not found or closed: $actorId")
