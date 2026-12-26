package game.game.modules.task.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.task.TaskService
import game.proto.TaskClaimReq

/*
 功能：领取任务及活跃度奖励。
 */
class MsgTaskClaimHandler : AbsPlayerRequestHandler<PlayerActor, TaskClaimReq>() {
    private val taskService: TaskService
        get() = SingletonFactory.getInst(TaskService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, taskClaimReq: TaskClaimReq) {
        taskService.handleTaskClaim(playerActor, taskClaimReq)
    }
}
