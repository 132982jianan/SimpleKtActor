package game.game.modules.ddz.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ddz.DdzService
import game.game.modules.player.actor.PlayerActor
import game.proto.DdzPassReq

/*
 功能：接收斗地主不出/过牌请求。
 */
class MsgDdzPassHandler : AbsPlayerRequestHandler<PlayerActor, DdzPassReq>() {
    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ddzPassReq: DdzPassReq) {
        ddzService.handleDdzPass(playerActor)
    }
}
