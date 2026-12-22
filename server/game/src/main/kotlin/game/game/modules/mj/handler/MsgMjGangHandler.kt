package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.model.Player
import game.proto.MjGangReq

/*
 功能：接收麻将杠牌请求（直杠/补杠/暗杠）。
 */
class MsgMjGangHandler : AbsPlayerRequestHandler<Player, MjGangReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mjGangReq: MjGangReq) {
        mjService.handleMjGang(player, mjGangReq)
    }
}
