package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.model.Player
import game.proto.MjPassReq

/*
 功能：接收麻将过牌请求（放弃吃/碰/杠/胡）。
 */
class MsgMjPassHandler : AbsPlayerRequestHandler<Player, MjPassReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mjPassReq: MjPassReq) {
        mjService.handleMjPass(player)
    }
}
