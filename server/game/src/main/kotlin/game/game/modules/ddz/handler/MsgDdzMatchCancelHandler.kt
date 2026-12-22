package game.game.modules.ddz.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ddz.DdzService
import game.game.modules.player.model.Player
import game.proto.DdzMatchCancelReq

/*
 功能：接收取消斗地主匹配的请求。
 */
class MsgDdzMatchCancelHandler : AbsPlayerRequestHandler<Player, DdzMatchCancelReq>() {
    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    override suspend fun handlePlayerRequest(player: Player, ddzMatchCancelReq: DdzMatchCancelReq) {
        ddzService.handleDdzMatchCancel(player)
    }
}
