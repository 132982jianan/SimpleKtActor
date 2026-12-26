package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgMarchRedirectReq

/*
 功能：接收客户端 自由行军改道/战中拉扯/切集火/扎营 请求并交由 SlgService 处理。
 */
class MsgSlgMarchRedirectHandler : AbsPlayerRequestHandler<PlayerActor, SlgMarchRedirectReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgMarchRedirectReq: SlgMarchRedirectReq) {
        slgService.handleMarchRedirect(playerActor, slgMarchRedirectReq)
    }
}
