package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgHeroStarUpReq

/*
 功能：接收客户端 英雄招募或信物升星 请求并交由 SlgService 处理。
 */
class MsgSlgHeroStarUpHandler : AbsPlayerRequestHandler<PlayerActor, SlgHeroStarUpReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgHeroStarUpReq: SlgHeroStarUpReq) {
        slgService.handleHeroStarUp(playerActor, slgHeroStarUpReq)
    }
}
