package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaMatchStartReq

/*
 功能：接收加入 5v5 真人公共匹配队列请求。
 */
class MsgMobaMatchStartHandler : AbsPlayerRequestHandler<Player, MobaMatchStartReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaMatchStartReq: MobaMatchStartReq) {
        mobaService.handleMatchStart(player)
    }
}
