package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.actor.PlayerActor
import game.proto.MjMatchStartReq

/*
 功能：接收开始指定场次麻将匹配请求。
 */
class MsgMjMatchStartHandler : AbsPlayerRequestHandler<PlayerActor, MjMatchStartReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mjMatchStartReq: MjMatchStartReq) {
        mjService.handleMjMatchStart(playerActor, mjMatchStartReq)
    }
}
