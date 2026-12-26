package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgWonderInfoReq

/*
 功能：接收客户端 查询王座奇观与关隘归属 请求并交由 SlgService 处理。
 */
class MsgSlgWonderInfoHandler : AbsPlayerRequestHandler<PlayerActor, SlgWonderInfoReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgWonderInfoReq: SlgWonderInfoReq) {
        slgService.handleWonderInfo(playerActor, slgWonderInfoReq)
    }
}
