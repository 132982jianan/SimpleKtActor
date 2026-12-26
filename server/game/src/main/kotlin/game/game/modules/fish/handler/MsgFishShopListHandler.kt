package game.game.modules.fish.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.fish.FishService
import game.game.modules.player.actor.PlayerActor
import game.proto.FishShopListReq

/*
 功能：接收查询捕鱼弹药商店货架与当前子弹余额请求。
 */
class MsgFishShopListHandler : AbsPlayerRequestHandler<PlayerActor, FishShopListReq>() {
    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, fishShopListReq: FishShopListReq) {
        fishService.handleFishShopList(playerActor)
    }
}
