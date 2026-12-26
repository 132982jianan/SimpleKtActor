package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.actor.PlayerActor
import game.proto.MjPengReq

/*
 功能：接收麻将碰牌请求。
 */
class MsgMjPengHandler : AbsPlayerRequestHandler<PlayerActor, MjPengReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mjPengReq: MjPengReq) {
        mjService.handleMjPeng(playerActor)
    }
}
