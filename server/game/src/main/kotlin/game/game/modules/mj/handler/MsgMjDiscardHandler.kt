package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.model.Player
import game.proto.MjDiscardReq

/*
 功能：接收麻将出牌请求。
 */
class MsgMjDiscardHandler : AbsPlayerRequestHandler<Player, MjDiscardReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mjDiscardReq: MjDiscardReq) {
        mjService.handleMjDiscard(player, mjDiscardReq)
    }
}
