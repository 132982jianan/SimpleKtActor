package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgMarchSpeedupReq

/*
 功能：接收客户端 行军加速 请求并交由 SlgService 处理。
 */
class MsgSlgMarchSpeedupHandler : AbsPlayerRequestHandler<PlayerActor, SlgMarchSpeedupReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgMarchSpeedupReq: SlgMarchSpeedupReq) {
        slgService.handleMarchSpeedup(playerActor, slgMarchSpeedupReq)
    }
}
