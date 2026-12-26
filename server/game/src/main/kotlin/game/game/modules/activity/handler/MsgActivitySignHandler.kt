package game.game.modules.activity.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.activity.ActivityService
import game.game.modules.player.actor.PlayerActor
import game.proto.ActivitySignReq

/*
 功能：处理签到活动每日签到与累签宝箱领取请求。
 */
class MsgActivitySignHandler : AbsPlayerRequestHandler<PlayerActor, ActivitySignReq>() {
    private val activityService: ActivityService
        get() = SingletonFactory.getInst(ActivityService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, activitySignReq: ActivitySignReq) {
        activityService.handleActivitySign(playerActor, activitySignReq)
    }
}
