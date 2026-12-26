package game.game.modules.ddz.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ddz.DdzService
import game.game.modules.player.actor.PlayerActor
import game.proto.DdzPlayReq

/*
 功能：接收斗地主出牌请求。
 */
class MsgDdzPlayHandler : AbsPlayerRequestHandler<PlayerActor, DdzPlayReq>() {
    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ddzPlayReq: DdzPlayReq) {
        ddzService.handleDdzPlay(playerActor, ddzPlayReq)
    }
}
