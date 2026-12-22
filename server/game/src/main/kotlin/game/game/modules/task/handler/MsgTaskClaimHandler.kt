package game.game.modules.task.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.task.TaskService
import game.proto.TaskClaimReq

/*
 功能：领取任务及活跃度奖励。
 */
class MsgTaskClaimHandler : AbsPlayerRequestHandler<Player, TaskClaimReq>() {
    private val taskService: TaskService
        get() = SingletonFactory.getInst(TaskService::class.java)

    override suspend fun handlePlayerRequest(player: Player, taskClaimReq: TaskClaimReq) {
        taskService.handleTaskClaim(player, taskClaimReq)
    }
}
