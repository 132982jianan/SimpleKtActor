package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaMatchCancelReq

/*
 功能：接收取消 5v5 真人公共匹配请求。
 */
class MsgMobaMatchCancelHandler : AbsPlayerRequestHandler<Player, MobaMatchCancelReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaMatchCancelReq: MobaMatchCancelReq) {
        mobaService.handleMatchCancel(player)
    }
}
