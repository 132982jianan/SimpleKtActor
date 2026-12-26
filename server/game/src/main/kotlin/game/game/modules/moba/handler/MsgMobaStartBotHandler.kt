package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.actor.PlayerActor
import game.proto.MobaStartBotReq

/*
 功能：接收开启快速人机 1v9 对局请求。
 */
class MsgMobaStartBotHandler : AbsPlayerRequestHandler<PlayerActor, MobaStartBotReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mobaStartBotReq: MobaStartBotReq) {
        mobaService.handleStartBot(playerActor, mobaStartBotReq)
    }
}
