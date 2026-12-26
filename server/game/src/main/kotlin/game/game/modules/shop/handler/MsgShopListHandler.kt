package game.game.modules.shop.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.shop.ShopService
import game.proto.ShopListReq

class MsgShopListHandler : AbsPlayerRequestHandler<PlayerActor, ShopListReq>() {
    private val shopService: ShopService
        get() = SingletonFactory.getInst(ShopService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, shopListReq: ShopListReq) {
        shopService.handleShopList(playerActor)
    }
}
