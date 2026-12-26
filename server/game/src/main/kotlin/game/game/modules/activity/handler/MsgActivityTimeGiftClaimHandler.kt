package game.game.modules.activity.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.activity.ActivityService
import game.game.modules.player.actor.PlayerActor
import game.proto.ActivityTimeGiftClaimReq

/*
 功能：领取定时吉时福利活动豆子奖励。
 */
class MsgActivityTimeGiftClaimHandler : AbsPlayerRequestHandler<PlayerActor, ActivityTimeGiftClaimReq>() {
    private val activityService: ActivityService
        get() = SingletonFactory.getInst(ActivityService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, activityTimeGiftClaimReq: ActivityTimeGiftClaimReq) {
        activityService.handleActivityTimeGiftClaim(playerActor, activityTimeGiftClaimReq)
    }
}
