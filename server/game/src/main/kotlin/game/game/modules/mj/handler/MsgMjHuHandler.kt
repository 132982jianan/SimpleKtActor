package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.actor.PlayerActor
import game.proto.MjHuReq

/*
 功能：接收麻将胡牌请求（自摸/点炮/抢杠胡）。
 */
class MsgMjHuHandler : AbsPlayerRequestHandler<PlayerActor, MjHuReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mjHuReq: MjHuReq) {
        mjService.handleMjHu(playerActor)
    }
}
