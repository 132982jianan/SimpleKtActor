package game.game.modules.event.model

import game.common.modules.event.model.IEventData
import game.game.modules.player.actor.PlayerActorState

/** 任务系统统一内部变化事件，由业务事件经 TaskCountManager 转换后发布。 */
data class TaskTypeCountEventData(
    val playerActorState: PlayerActorState?,
    val taskType: Int,
    val taskTarget: Int,
    val count: Long,
    val eventTimeMillis: Long,
    val targetOwnerSet: Set<Int>? = null,
) : IEventData
