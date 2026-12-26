package game.game.modules.auction.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.auction.AuctionService
import game.game.modules.player.actor.PlayerActor
import game.proto.AuctionBuyReq

/*
 功能：接收客户端一口价购买拍卖商品请求，交由 AuctionService 预扣豆子并完成成交。
 */
class MsgAuctionBuyHandler : AbsPlayerRequestHandler<PlayerActor, AuctionBuyReq>() {
    private val auctionService: AuctionService
        get() = SingletonFactory.getInst(AuctionService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, auctionBuyReq: AuctionBuyReq) {
        auctionService.handleAuctionBuy(playerActor, auctionBuyReq)
    }
}
