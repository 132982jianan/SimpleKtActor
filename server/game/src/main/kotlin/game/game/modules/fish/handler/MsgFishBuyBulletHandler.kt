package game.game.modules.fish.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.fish.FishService
import game.game.modules.player.actor.PlayerActor
import game.proto.FishBuyBulletReq

/*
 功能：接收消耗大厅豆子购买炮塔子弹包请求。
 */
class MsgFishBuyBulletHandler : AbsPlayerRequestHandler<PlayerActor, FishBuyBulletReq>() {
    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, fishBuyBulletReq: FishBuyBulletReq) {
        fishService.handleFishBuyBullet(playerActor, fishBuyBulletReq)
    }
}
