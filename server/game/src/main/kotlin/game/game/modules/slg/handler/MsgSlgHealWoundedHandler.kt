package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgHealWoundedReq

/*
 功能：接收客户端 发起医院治疗重伤兵 请求并交由 SlgService 处理。
 */
class MsgSlgHealWoundedHandler : AbsPlayerRequestHandler<Player, SlgHealWoundedReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgHealWoundedReq: SlgHealWoundedReq) {
        slgService.handleHealWounded(player, slgHealWoundedReq)
    }
}
