package game.game.modules.shop.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.shop.ShopService
import game.proto.ShopBuyReq

class MsgShopBuyHandler : AbsPlayerRequestHandler<Player, ShopBuyReq>() {
    private val shopService: ShopService
        get() = SingletonFactory.getInst(ShopService::class.java)

    override suspend fun handlePlayerRequest(player: Player, shopBuyReq: ShopBuyReq) {
        shopService.handleShopBuy(player, shopBuyReq)
    }
}
