package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.model.Player
import game.proto.MjTrusteeReq

/*
 功能：接收麻将手动开启或取消托管请求。
 */
class MsgMjTrusteeHandler : AbsPlayerRequestHandler<Player, MjTrusteeReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mjTrusteeReq: MjTrusteeReq) {
        mjService.handleMjTrustee(player, mjTrusteeReq)
    }
}
