package game.game.modules.ddz.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ddz.DdzService
import game.game.modules.player.actor.PlayerActor
import game.proto.DdzMatchCancelReq

/*
 功能：接收取消斗地主匹配的请求。
 */
class MsgDdzMatchCancelHandler : AbsPlayerRequestHandler<PlayerActor, DdzMatchCancelReq>() {
    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ddzMatchCancelReq: DdzMatchCancelReq) {
        ddzService.handleDdzMatchCancel(playerActor)
    }
}
