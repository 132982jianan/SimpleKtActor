package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.actor.PlayerActor
import game.proto.MjTrusteeReq

/*
 功能：接收麻将手动开启或取消托管请求。
 */
class MsgMjTrusteeHandler : AbsPlayerRequestHandler<PlayerActor, MjTrusteeReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mjTrusteeReq: MjTrusteeReq) {
        mjService.handleMjTrustee(playerActor, mjTrusteeReq)
    }
}
