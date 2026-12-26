package game.game.modules.auction.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.auction.AuctionService
import game.game.modules.player.actor.PlayerActor
import game.proto.AuctionListReq

/*
 功能：接收客户端查询拍卖市场列表、我的上架与公共成交记录请求，交由 AuctionService 处理。
 */
class MsgAuctionListHandler : AbsPlayerRequestHandler<PlayerActor, AuctionListReq>() {
    private val auctionService: AuctionService
        get() = SingletonFactory.getInst(AuctionService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, auctionListReq: AuctionListReq) {
        auctionService.handleAuctionList(playerActor, auctionListReq)
    }
}
