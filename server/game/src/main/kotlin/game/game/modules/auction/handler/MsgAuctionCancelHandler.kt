package game.game.modules.auction.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.auction.AuctionService
import game.game.modules.player.model.Player
import game.proto.AuctionCancelReq

/*
 功能：接收客户端下架积分商品请求，交由 AuctionService 撤单并退回积分。
 */
class MsgAuctionCancelHandler : AbsPlayerRequestHandler<Player, AuctionCancelReq>() {
    private val auctionService: AuctionService
        get() = SingletonFactory.getInst(AuctionService::class.java)

    override suspend fun handlePlayerRequest(player: Player, auctionCancelReq: AuctionCancelReq) {
        auctionService.handleAuctionCancel(player, auctionCancelReq)
    }
}
