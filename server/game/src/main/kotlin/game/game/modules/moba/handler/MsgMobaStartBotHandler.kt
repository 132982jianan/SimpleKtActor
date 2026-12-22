package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaStartBotReq

/*
 功能：接收开启快速人机 1v9 对局请求。
 */
class MsgMobaStartBotHandler : AbsPlayerRequestHandler<Player, MobaStartBotReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaStartBotReq: MobaStartBotReq) {
        mobaService.handleStartBot(player, mobaStartBotReq)
    }
}
