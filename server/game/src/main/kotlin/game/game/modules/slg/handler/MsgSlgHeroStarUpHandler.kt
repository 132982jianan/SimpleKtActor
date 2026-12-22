package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgHeroStarUpReq

/*
 功能：接收客户端 英雄招募或信物升星 请求并交由 SlgService 处理。
 */
class MsgSlgHeroStarUpHandler : AbsPlayerRequestHandler<Player, SlgHeroStarUpReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgHeroStarUpReq: SlgHeroStarUpReq) {
        slgService.handleHeroStarUp(player, slgHeroStarUpReq)
    }
}
