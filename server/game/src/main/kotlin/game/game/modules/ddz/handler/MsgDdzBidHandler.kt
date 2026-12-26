package game.game.modules.ddz.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ddz.DdzService
import game.game.modules.player.actor.PlayerActor
import game.proto.DdzBidReq

/*
 功能：接收斗地主叫分请求。
 */
class MsgDdzBidHandler : AbsPlayerRequestHandler<PlayerActor, DdzBidReq>() {
    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ddzBidReq: DdzBidReq) {
        ddzService.handleDdzBid(playerActor, ddzBidReq)
    }
}
