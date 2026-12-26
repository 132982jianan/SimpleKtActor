package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgResourceCollectReq

/*
 功能：接收客户端 收取内城资源田累计产出 请求并交由 SlgService 处理。
 */
class MsgSlgResourceCollectHandler : AbsPlayerRequestHandler<PlayerActor, SlgResourceCollectReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgResourceCollectReq: SlgResourceCollectReq) {
        slgService.handleResourceCollect(playerActor, slgResourceCollectReq)
    }
}
