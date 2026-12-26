package game.game.modules.task.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.task.TaskService
import game.proto.TaskListReq

/*
 功能：查询玩家任务清单。
 */
class MsgTaskListHandler : AbsPlayerRequestHandler<PlayerActor, TaskListReq>() {
    private val taskService: TaskService
        get() = SingletonFactory.getInst(TaskService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, taskListReq: TaskListReq) {
        taskService.handleTaskList(playerActor)
    }
}
