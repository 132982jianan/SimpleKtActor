package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.model.Player
import game.proto.MjHuReq

/*
 功能：接收麻将胡牌请求（自摸/点炮/抢杠胡）。
 */
class MsgMjHuHandler : AbsPlayerRequestHandler<Player, MjHuReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(player: Player, request: MjHuReq) {
        mjService.handleMjHu(player)
    }
}
