package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgMarchCreateReq

/*
 功能：接收客户端 英雄带兵编队出征 请求并交由 SlgService 处理。
 */
class MsgSlgMarchCreateHandler : AbsPlayerRequestHandler<PlayerActor, SlgMarchCreateReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgMarchCreateReq: SlgMarchCreateReq) {
        slgService.handleMarchCreate(playerActor, slgMarchCreateReq)
    }
}
