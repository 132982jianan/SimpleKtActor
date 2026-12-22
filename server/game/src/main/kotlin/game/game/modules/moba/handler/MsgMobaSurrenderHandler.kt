package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaSurrenderReq

/*
 功能：接收发起投降、投降表决或快速人机主动认输请求。
 */
class MsgMobaSurrenderHandler : AbsPlayerRequestHandler<Player, MobaSurrenderReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaSurrenderReq: MobaSurrenderReq) {
        mobaService.handleSurrender(player, mobaSurrenderReq)
    }
}
