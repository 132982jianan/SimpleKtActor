package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgMarchSpeedupReq

/*
 功能：接收客户端 行军加速 请求并交由 SlgService 处理。
 */
class MsgSlgMarchSpeedupHandler : AbsPlayerRequestHandler<Player, SlgMarchSpeedupReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgMarchSpeedupReq: SlgMarchSpeedupReq) {
        slgService.handleMarchSpeedup(player, slgMarchSpeedupReq)
    }
}
