package game.game.modules.task.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.task.TaskService
import game.proto.TaskListReq

/*
 功能：查询玩家任务清单。
 */
class MsgTaskListHandler : AbsPlayerRequestHandler<Player, TaskListReq>() {
    private val taskService: TaskService
        get() = SingletonFactory.getInst(TaskService::class.java)

    override suspend fun handlePlayerRequest(player: Player, taskListReq: TaskListReq) {
        taskService.handleTaskList(player)
    }
}
