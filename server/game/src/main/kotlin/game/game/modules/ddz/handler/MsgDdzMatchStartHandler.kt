package game.game.modules.ddz.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ddz.DdzService
import game.game.modules.player.actor.PlayerActor
import game.proto.DdzMatchStartReq

/*
 功能：接收开始指定场次斗地主匹配的请求。
 */
class MsgDdzMatchStartHandler : AbsPlayerRequestHandler<PlayerActor, DdzMatchStartReq>() {
    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ddzMatchStartReq: DdzMatchStartReq) {
        ddzService.handleDdzMatchStart(playerActor, ddzMatchStartReq)
    }
}
