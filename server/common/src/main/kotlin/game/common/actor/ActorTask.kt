package game.common.actor

import com.google.protobuf.MessageLite

/**
 * Actor 消息处理器封装，区分是否允许 spawn 以及是否允许已存在 Actor 接收 request。
 */
class ActorTask<
    ActorId : ActorIdBase,
    ActorState : ActorStateBase<ActorId>,
    Answer : MessageLite,
    Ask : MessageLite,
>(
    val spawn: Boolean,
    val request: Boolean,
    val func: suspend (Actor<ActorId, ActorState>, Ask, Boolean) -> Answer,
)
