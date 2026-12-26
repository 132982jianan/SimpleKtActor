package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.actor.PlayerActor
import game.proto.MjPassReq

/*
 功能：接收麻将过牌请求（放弃吃/碰/杠/胡）。
 */
class MsgMjPassHandler : AbsPlayerRequestHandler<PlayerActor, MjPassReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mjPassReq: MjPassReq) {
        mjService.handleMjPass(playerActor)
    }
}
