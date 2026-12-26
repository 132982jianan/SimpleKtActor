package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgCityRelocateReq

/*
 功能：接收客户端 执行主城随机或定点迁城 请求并交由 SlgService 处理。
 */
class MsgSlgCityRelocateHandler : AbsPlayerRequestHandler<PlayerActor, SlgCityRelocateReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgCityRelocateReq: SlgCityRelocateReq) {
        slgService.handleCityRelocate(playerActor, slgCityRelocateReq)
    }
}
