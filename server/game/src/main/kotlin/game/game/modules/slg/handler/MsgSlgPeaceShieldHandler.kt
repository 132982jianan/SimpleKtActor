package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgPeaceShieldReq

/*
 功能：接收客户端 开启主城和平护盾 请求并交由 SlgService 处理。
 */
class MsgSlgPeaceShieldHandler : AbsPlayerRequestHandler<Player, SlgPeaceShieldReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgPeaceShieldReq: SlgPeaceShieldReq) {
        slgService.handlePeaceShield(player, slgPeaceShieldReq)
    }
}
