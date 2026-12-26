package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.actor.PlayerActor
import game.proto.MjGangReq

/*
 功能：接收麻将杠牌请求（直杠/补杠/暗杠）。
 */
class MsgMjGangHandler : AbsPlayerRequestHandler<PlayerActor, MjGangReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mjGangReq: MjGangReq) {
        mjService.handleMjGang(playerActor, mjGangReq)
    }
}
