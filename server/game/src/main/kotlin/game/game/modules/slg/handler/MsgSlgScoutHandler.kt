package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgScoutReq

/*
 功能：接收客户端 派出高速斥候侦查目标 请求并交由 SlgService 处理。
 */
class MsgSlgScoutHandler : AbsPlayerRequestHandler<PlayerActor, SlgScoutReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgScoutReq: SlgScoutReq) {
        slgService.handleScout(playerActor, slgScoutReq)
    }
}
