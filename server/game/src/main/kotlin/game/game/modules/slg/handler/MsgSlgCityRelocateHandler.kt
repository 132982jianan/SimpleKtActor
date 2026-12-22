package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgCityRelocateReq

/*
 功能：接收客户端 执行主城随机或定点迁城 请求并交由 SlgService 处理。
 */
class MsgSlgCityRelocateHandler : AbsPlayerRequestHandler<Player, SlgCityRelocateReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgCityRelocateReq: SlgCityRelocateReq) {
        slgService.handleCityRelocate(player, slgCityRelocateReq)
    }
}
