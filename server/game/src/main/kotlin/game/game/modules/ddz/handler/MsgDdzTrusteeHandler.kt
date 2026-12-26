package game.game.modules.ddz.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ddz.DdzService
import game.game.modules.player.actor.PlayerActor
import game.proto.DdzTrusteeReq

/*
 功能：接收斗地主手动切换托管状态请求。
 */
class MsgDdzTrusteeHandler : AbsPlayerRequestHandler<PlayerActor, DdzTrusteeReq>() {
    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ddzTrusteeReq: DdzTrusteeReq) {
        ddzService.handleDdzTrustee(playerActor, ddzTrusteeReq)
    }
}
