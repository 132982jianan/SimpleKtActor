package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.actor.PlayerActor
import game.proto.MjChiReq

/*
 功能：接收麻将吃牌请求。
 */
class MsgMjChiHandler : AbsPlayerRequestHandler<PlayerActor, MjChiReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mjChiReq: MjChiReq) {
        mjService.handleMjChi(playerActor, mjChiReq)
    }
}
