package game.game.modules.activity.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.activity.ActivityService
import game.game.modules.player.model.Player
import game.proto.ActivityListReq

/*
 功能：查询当前玩家开放的活动列表。
 */
class MsgActivityListHandler : AbsPlayerRequestHandler<Player, ActivityListReq>() {
    private val activityService: ActivityService
        get() = SingletonFactory.getInst(ActivityService::class.java)

    override suspend fun handlePlayerRequest(player: Player, activityListReq: ActivityListReq) {
        activityService.handleActivityList(player)
    }
}
