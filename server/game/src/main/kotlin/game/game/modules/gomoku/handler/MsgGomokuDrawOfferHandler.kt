package game.game.modules.gomoku.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.gomoku.GomokuService
import game.game.modules.player.actor.PlayerActor
import game.proto.GomokuDrawOfferReq

/*
 功能：接收五子棋发起求和请求。
 */
class MsgGomokuDrawOfferHandler : AbsPlayerRequestHandler<PlayerActor, GomokuDrawOfferReq>() {
    private val gomokuService: GomokuService
        get() = SingletonFactory.getInst(GomokuService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, gomokuDrawOfferReq: GomokuDrawOfferReq) {
        gomokuService.handleGomokuDrawOffer(playerActor)
    }
}
