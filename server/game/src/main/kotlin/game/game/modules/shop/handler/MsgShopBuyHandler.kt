package game.game.modules.shop.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.shop.ShopService
import game.proto.ShopBuyReq

class MsgShopBuyHandler : AbsPlayerRequestHandler<PlayerActor, ShopBuyReq>() {
    private val shopService: ShopService
        get() = SingletonFactory.getInst(ShopService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, shopBuyReq: ShopBuyReq) {
        shopService.handleShopBuy(playerActor, shopBuyReq)
    }
}
