package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaCustomLeaveReq

/*
 功能：接收退出好友约战房请求。
 */
class MsgMobaCustomLeaveHandler : AbsPlayerRequestHandler<Player, MobaCustomLeaveReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaCustomLeaveReq: MobaCustomLeaveReq) {
        mobaService.handleCustomLeave(player)
    }
}
