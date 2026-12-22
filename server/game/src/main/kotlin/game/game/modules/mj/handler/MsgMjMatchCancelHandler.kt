package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.model.Player
import game.proto.MjMatchCancelReq

/*
 功能：接收取消麻将匹配请求。
 */
class MsgMjMatchCancelHandler : AbsPlayerRequestHandler<Player, MjMatchCancelReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mjMatchCancelReq: MjMatchCancelReq) {
        mjService.handleMjMatchCancel(player)
    }
}
