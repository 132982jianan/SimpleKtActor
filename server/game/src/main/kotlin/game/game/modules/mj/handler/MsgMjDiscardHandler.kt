package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.actor.PlayerActor
import game.proto.MjDiscardReq

/*
 功能：接收麻将出牌请求。
 */
class MsgMjDiscardHandler : AbsPlayerRequestHandler<PlayerActor, MjDiscardReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mjDiscardReq: MjDiscardReq) {
        mjService.handleMjDiscard(playerActor, mjDiscardReq)
    }
}
