package game.game.modules.auction.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.auction.AuctionService
import game.game.modules.player.actor.PlayerActor
import game.proto.AuctionCreateReq

/*
 功能：接收客户端上架积分商品请求，交由 AuctionService 校验并执行预扣上架。
 */
class MsgAuctionCreateHandler : AbsPlayerRequestHandler<PlayerActor, AuctionCreateReq>() {
    private val auctionService: AuctionService
        get() = SingletonFactory.getInst(AuctionService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, auctionCreateReq: AuctionCreateReq) {
        auctionService.handleAuctionCreate(playerActor, auctionCreateReq)
    }
}
